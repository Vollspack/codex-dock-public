package dock

import (
	"codexdock/internal/codex"
	"context"
	"encoding/json"
	"errors"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
)

const asyncFixture = `{"type":"agentMessage","id":"async-q","delivery":"async","questions":[{"title":"Which style?","options":["Short","Long"]}]}`

type asyncBackend struct {
	commandBackend
	sent   int
	failed bool
	input  any
}

func (b *asyncBackend) Call(ctx context.Context, m string, p any) (json.RawMessage, error) {
	switch m {
	case "thread/turns/list":
		return json.RawMessage(`{"data":[{"id":"turn-q","items":[{"type":"agentMessage","id":"final","text":"done"}]}],"nextCursor":null}`), nil
	case "thread/items/list":
		return json.RawMessage(`{"data":[{"turnId":"turn-q","item":` + asyncFixture + `},{"turnId":"turn-q","item":{"type":"agentMessage","id":"final","text":"done"}}],"nextCursor":null}`), nil
	case "turn/start":
		b.sent++
		b.input = p
		if b.failed {
			return nil, context.DeadlineExceeded
		}
		return json.RawMessage(`{"turn":{"id":"reply"}}`), nil
	}
	return b.commandBackend.Call(ctx, m, p)
}
func TestAsyncHistoryIncludesQuestionOmittedBySummary(t *testing.T) {
	s := NewServer(identity(t), nil)
	b := &asyncBackend{}
	raw, e := s.historyWithQuestions(context.Background(), b, "test-thread", "")
	if e != nil {
		t.Fatal(e)
	}
	if !strings.Contains(string(raw), `"delivery":"async"`) || !strings.Contains(string(raw), `"id":"final"`) {
		t.Fatal("missing structured question or summary")
	}
}
func TestAsyncAnswerIsBoundAndNeverSentTwice(t *testing.T) {
	s := NewServer(identity(t), nil)
	b := &asyncBackend{}
	cmd := Command{Action: "async_answer", Thread: "test-thread", Turn: "turn-q", Request: "async-q", Answers: map[string]string{"0": "Short"}}
	if _, e := s.answerAsync(context.Background(), b, cmd); e != nil {
		t.Fatal(e)
	}
	if _, e := s.answerAsync(context.Background(), b, cmd); e == nil || b.sent != 1 {
		t.Fatal("duplicate answer")
	}
	raw, _ := json.Marshal(b.input)
	if !strings.Contains(string(raw), "Which style?") || !strings.Contains(string(raw), "Short") || !strings.Contains(string(raw), "async-q") {
		t.Fatal("missing question association")
	}
	if s.Identity.asyncStates("other")["async-q"] != "" {
		t.Fatal("state leaked to another thread")
	}
}
func TestAsyncUncertainAndPersistence(t *testing.T) {
	var saved []byte
	id, e := NewIdentity(nil, func(b []byte) error { saved = append([]byte{}, b...); return nil })
	if e != nil {
		t.Fatal(e)
	}
	s := NewServer(id, nil)
	b := &asyncBackend{failed: true}
	cmd := Command{Thread: "test-thread", Turn: "turn-q", Request: "async-q", Answers: map[string]string{"0": "Short"}}
	if _, e = s.answerAsync(context.Background(), b, cmd); e == nil {
		t.Fatal("timeout hidden")
	}
	restored, e := NewIdentity(saved, nil)
	if e != nil {
		t.Fatal(e)
	}
	s = NewServer(restored, nil)
	if _, e = s.answerAsync(context.Background(), b, cmd); e == nil || b.sent != 1 {
		t.Fatal("replayed after restart")
	}
	if s.Identity.asyncStates(cmd.Thread)[asyncKey(cmd.Turn, cmd.Request)] != "uncertain" {
		t.Fatal("unknown delivery not retained")
	}
}
func TestAsyncConcurrentReservationAndSaveFailure(t *testing.T) {
	i := identity(t)
	var winners atomic.Int32
	var wg sync.WaitGroup
	for n := 0; n < 20; n++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			if i.reserveAsync("thread", "q") == nil {
				winners.Add(1)
			}
		}()
	}
	wg.Wait()
	if winners.Load() != 1 {
		t.Fatal("multiple devices reserved same question")
	}
	i.persist = func([]byte) error { return errors.New("disk full") }
	if i.reserveAsync("thread", "another") == nil {
		t.Fatal("unsaved reservation accepted")
	}
	if i.asyncStates("thread")["another"] != "" {
		t.Fatal("failed save retained reservation")
	}
}
func TestAsyncValidationAndDismiss(t *testing.T) {
	s := NewServer(identity(t), nil)
	b := &asyncBackend{}
	for _, cmd := range []Command{{Turn: "turn-q", Request: "wrong", Answers: map[string]string{"0": "Short"}}, {Turn: "turn-q", Request: "async-q", Answers: map[string]string{"other": "Short"}}, {Turn: "turn-q", Request: "async-q", Answers: map[string]string{"0": " "}}} {
		if _, e := s.answerAsync(context.Background(), b, cmd); e == nil {
			t.Fatal("invalid answer accepted")
		}
	}
	if b.sent != 0 {
		t.Fatal("invalid answers sent")
	}
	if _, e := s.answerAsync(context.Background(), b, Command{Action: "dismiss_async", Thread: "test-thread", Turn: "turn-q", Request: "async-q"}); e != nil {
		t.Fatal(e)
	}
	if b.sent != 0 || s.Identity.asyncStates("test-thread")[asyncKey("turn-q", "async-q")] != "dismissed" {
		t.Fatal("dismiss sent input")
	}
}

type legacyAsyncBackend struct {
	asyncBackend
	fullCalls int
}

func (b *legacyAsyncBackend) Call(ctx context.Context, m string, p any) (json.RawMessage, error) {
	if m == "thread/items/list" {
		return nil, codex.ErrMethodUnsupported
	}
	if m == "thread/turns/list" {
		params := p.(map[string]any)
		if params["itemsView"] == "full" {
			b.fullCalls++
			return json.RawMessage(`{"data":[{"id":"turn-q","items":[` + asyncFixture + `,{"type":"agentMessage","id":"final","text":"done"}]}],"nextCursor":null}`), nil
		}
	}
	return b.asyncBackend.Call(ctx, m, p)
}
func TestAsyncLegacyHistoryAndTurnScopedIdentity(t *testing.T) {
	s := NewServer(identity(t), nil)
	b := &legacyAsyncBackend{}
	raw, e := s.historyWithQuestions(context.Background(), b, "test-thread", "")
	if e != nil || !strings.Contains(string(raw), `"delivery":"async"`) {
		t.Fatal("legacy async missing", e)
	}
	cmd := Command{Thread: "test-thread", Turn: "turn-q", Request: "async-q", Answers: map[string]string{"0": "Short"}}
	if _, e = s.answerAsync(context.Background(), b, cmd); e != nil {
		t.Fatal(e)
	}
	if s.Identity.asyncStates(cmd.Thread)[asyncKey(cmd.Turn, cmd.Request)] != "answered" {
		t.Fatal("answer not persisted")
	}
	if e = s.Identity.reserveAsync(cmd.Thread, asyncKey("different-turn", cmd.Request)); e != nil {
		t.Fatal("reused legacy ID incorrectly blocks another turn")
	}
}
