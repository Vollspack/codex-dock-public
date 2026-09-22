package dock

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"
)

type requestCall struct {
	Method string
	Params any
}
type commandBackend struct {
	fake
	log      []requestCall
	effort   string
	model    string
	active   bool
	failRead bool
}

func (b *commandBackend) Call(_ context.Context, m string, p any) (json.RawMessage, error) {
	b.log = append(b.log, requestCall{m, p})
	switch m {
	case "thread/read":
		if b.failRead {
			return nil, errors.New("read failed")
		}
		state := "idle"
		if b.active {
			state = "active"
		}
		raw, _ := json.Marshal(map[string]any{"thread": map[string]any{"id": "test-thread", "name": "Test", "cwd": "/test", "model": b.model, "reasoningEffort": b.effort, "status": map[string]string{"type": state}, "source": "cli", "threadSource": "user"}})
		return raw, nil
	case "thread/loaded/list":
		return json.RawMessage(`{"data":["test-thread"],"nextCursor":"page2"}`), nil
	case "thread/list":
		return json.RawMessage(`{"data":[{"id":"saved-thread","status":{"type":"notLoaded"}}],"nextCursor":"older"}`), nil
	case "model/list":
		return json.RawMessage(`{"data":[{"model":"test-model","displayName":"Test Model","defaultReasoningEffort":"low","supportedReasoningEfforts":[{"reasoningEffort":"low"},{"reasoningEffort":"high"}]}]}`), nil
	case "thread/settings/update":
		params := p.(map[string]any)
		if model, ok := params["model"].(string); ok {
			b.model = model
		}
		if effort, ok := params["effort"].(string); ok {
			b.effort = effort
		}
		return json.RawMessage(`{}`), nil
	case "account/rateLimits/read":
		return json.RawMessage(`{"rateLimits":{"primary":{"usedPercent":25,"windowDurationMins":300}}}`), nil
	case "thread/turns/list":
		return json.RawMessage(`{"data":[{"id":"live-turn","status":"inProgress"}]}`), nil
	}
	return json.RawMessage(`{}`), nil
}
func TestSlashStatusReadsRealDataAndDoesNotStartTurn(t *testing.T) {
	b := &commandBackend{model: "original-model"}
	r, e := runCommand(context.Background(), b, Command{Thread: "test-thread", Text: " /Status "})
	if e != nil || !strings.Contains(r.Text, "original-model") || !strings.Contains(r.Text, "25 %") {
		t.Fatalf("status: %+v %v", r, e)
	}
	for _, c := range b.log {
		if c.Method == "turn/start" {
			t.Fatal("status invoked model")
		}
	}
}
func TestUnknownSlashDoesNotReachBackend(t *testing.T) {
	b := &commandBackend{}
	_, e := runCommand(context.Background(), b, Command{Thread: "test-thread", Text: "/shell rm whatever"})
	if e == nil || len(b.log) != 0 {
		t.Fatal("unknown command executed")
	}
}
func TestModelSwitchIsValidatedAndBlockedDuringTurn(t *testing.T) {
	for _, tc := range []struct {
		arg     string
		active  bool
		wantErr bool
	}{{"test-model", false, false}, {"unknown", false, true}, {"test-model", true, true}} {
		b := &commandBackend{model: "original", active: tc.active}
		r, e := runCommand(context.Background(), b, Command{Thread: "test-thread", Text: "/model " + tc.arg})
		if (e != nil) != tc.wantErr {
			t.Fatalf("%+v: %v", tc, e)
		}
		if !tc.wantErr && r.Thread.Model != "test-model" {
			t.Fatal("model not read back")
		}
		if tc.wantErr {
			for _, c := range b.log {
				if c.Method == "thread/settings/update" {
					t.Fatal("invalid model changed")
				}
			}
		}
	}
}
func TestStopUsesActualRunningTurn(t *testing.T) {
	b := &commandBackend{active: true}
	_, e := runCommand(context.Background(), b, Command{Thread: "test-thread", Text: "/stop"})
	if e != nil {
		t.Fatal(e)
	}
	c := b.log[len(b.log)-1]
	if c.Method != "turn/interrupt" || c.Params.(map[string]any)["turnId"] != "live-turn" {
		t.Fatal(c)
	}
}
func TestSessionPagesPreserveCursorAndIdleThreads(t *testing.T) {
	b := &commandBackend{}
	p, e := ListSessions(context.Background(), b, false, "")
	if e != nil || len(p.Data) != 1 || p.NextCursor != "page2" {
		t.Fatalf("%+v %v", p, e)
	}
	p, e = ListSessions(context.Background(), b, true, "cursor")
	if e != nil || p.Data[0].ID != "saved-thread" || p.NextCursor != "older" {
		t.Fatalf("%+v %v", p, e)
	}
	if b.log[len(b.log)-1].Params.(map[string]any)["cursor"] != "cursor" {
		t.Fatal("cursor lost")
	}
}
func TestSessionReadFailureIsNotSuccessfulEmptyList(t *testing.T) {
	_, e := ListSessions(context.Background(), &commandBackend{failRead: true}, false, "")
	if e == nil {
		t.Fatal("failure hidden")
	}
}
func TestSlashDetectionAndArguments(t *testing.T) {
	for _, text := range []string{"/status", " /Status", "/unknown", "/tmp/a"} {
		if !isSlash(text) {
			t.Fatal(text)
		}
	}
	if isSlash("question /status") {
		t.Fatal("normal text captured")
	}
	name, arg := slashParts(" /Rename  Mein Name ")
	if name != "/rename" || arg != "Mein Name" {
		t.Fatal(name, arg)
	}
}

func TestReasoningUsesModelCatalogAndReadback(t *testing.T) {
	for _, tc := range []struct {
		effort string
		active bool
		reject bool
	}{{"high", false, false}, {"invented", false, true}, {"high", true, true}} {
		b := &commandBackend{model: "test-model", effort: "low", active: tc.active}
		r, err := runCommand(context.Background(), b, Command{Thread: "test-thread", Text: "/reasoning " + tc.effort})
		if (err != nil) != tc.reject {
			t.Fatalf("%+v: %v", tc, err)
		}
		writes := 0
		for _, c := range b.log {
			if c.Method == "thread/settings/update" {
				writes++
				params := c.Params.(map[string]any)
				if len(params) != 2 || params["effort"] != "high" {
					t.Fatal(params)
				}
			}
		}
		if tc.reject && writes != 0 {
			t.Fatal("invalid settings were written")
		}
		if !tc.reject && (writes != 1 || r.Thread.ReasoningEffort != "high") {
			t.Fatal("missing readback")
		}
	}
}
func TestSettingsReadIncludesOptionsAndUsageWithoutMutation(t *testing.T) {
	b := &commandBackend{model: "test-model", effort: "low"}
	r, err := runCommand(context.Background(), b, Command{Thread: "test-thread", Text: "/settings"})
	if err != nil || len(r.Models) != 1 || len(r.Models[0].SupportedReasoningEfforts) != 2 || len(r.Limits) != 1 || r.Limits[0].Primary.UsedPercent != 25 {
		t.Fatalf("%+v %v", r, err)
	}
	for _, c := range b.log {
		if c.Method == "thread/settings/update" || c.Method == "turn/start" {
			t.Fatal("read mutated thread")
		}
	}
}

type usageBackend struct {
	fake
	payload string
}

func (b *usageBackend) Call(_ context.Context, m string, p any) (json.RawMessage, error) {
	return json.RawMessage(b.payload), nil
}
func TestCreditsPreservedEvenWithoutRateWindows(t *testing.T) {
	for _, payload := range []string{`{"rateLimits":{"credits":{"balance":"1626.50","hasCredits":true,"unlimited":false}}}`, `{"rateLimitsByLimitId":{"codex":{"credits":{"balance":"1626.50","hasCredits":true,"unlimited":false}}}}`, `{"rateLimits":{"credits":{"balance":"1626.50","hasCredits":true,"unlimited":false}},"rateLimitsByLimitId":{"codex":{}}}`} {
		limits := readLimits(context.Background(), &usageBackend{payload: payload})
		if len(limits) != 1 || limits[0].Credits == nil || limits[0].Credits.Balance == nil || *limits[0].Credits.Balance != "1626.50" {
			t.Fatalf("missing credits: %+v", limits)
		}
	}
}
