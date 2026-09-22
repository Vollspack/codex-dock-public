package dock

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"sort"
	"strings"
	"time"
)

// userError is safe fixed text, never a raw backend/transport error.
type userError string

func (e userError) Error() string { return string(e) }
func slashParts(text string) (string, string) {
	fields := strings.Fields(strings.TrimSpace(text))
	if len(fields) == 0 {
		return "", ""
	}
	return strings.ToLower(fields[0]), strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(text), fields[0]))
}
func isSlash(text string) bool { return strings.HasPrefix(strings.TrimSpace(text), "/") }

const commandHelp = "/status — Session, Modell und Limits\n/model — verfügbare Modelle\n/model MODELL — Modell dieser Session wechseln\n/reasoning [STUFE] — Reasoning anzeigen oder ändern\n/rename NAME — Session umbenennen\n/compact — Verlauf komprimieren\n/stop — laufende Arbeit unterbrechen\n/help — diese Hilfe\n\nCLI-Dialoge und weitere Kommandos werden hier nicht unterstützt; sie werden niemals als Chattext gesendet."

type commandResult struct {
	Text      string            `json:"text"`
	Thread    *ThreadSummary    `json:"thread,omitempty"`
	Models    []modelOption     `json:"models,omitempty"`
	Reasoning []reasoningOption `json:"reasoning,omitempty"`
	Limits    []limitOption     `json:"limits,omitempty"`
}
type modelOption struct {
	Model                     string            `json:"model"`
	DisplayName               string            `json:"displayName"`
	DefaultReasoningEffort    string            `json:"defaultReasoningEffort"`
	SupportedReasoningEfforts []reasoningOption `json:"supportedReasoningEfforts"`
}

func models(ctx context.Context, b Backend) ([]modelOption, error) {
	out := []modelOption{}
	cursor := ""
	for page := 0; page < 20; page++ {
		raw, err := b.Call(ctx, "model/list", map[string]any{"limit": 100, "cursor": nullableCursor(cursor)})
		if err != nil {
			return nil, err
		}
		var result struct {
			Data       []modelOption `json:"data"`
			NextCursor string        `json:"nextCursor"`
		}
		if err = json.Unmarshal(raw, &result); err != nil {
			return nil, err
		}
		out = append(out, result.Data...)
		if result.NextCursor == "" {
			return out, nil
		}
		if result.NextCursor == cursor {
			return nil, errors.New("repeating cursor")
		}
		cursor = result.NextCursor
	}
	return nil, errors.New("model catalog too large")
}
func runCommand(ctx context.Context, b Backend, cmd Command) (commandResult, error) {
	name, arg := slashParts(cmd.Text)
	result := commandResult{}
	if name == "/help" && arg == "" {
		result.Text = commandHelp
		return result, nil
	}
	supported := name == "/reasoning" || name == "/settings" || name == "/status" || name == "/model" || name == "/rename" || name == "/compact" || name == "/stop"
	if !supported {
		return result, userError("Dieses CLI-Kommando ist in Codex Dock nicht verfügbar. /help zeigt die unterstützten Kommandos.")
	}
	t, err := readThread(ctx, b, cmd.Thread)
	if err != nil {
		return result, err
	}
	result.Thread = &t
	var state struct {
		Type string `json:"type"`
	}
	json.Unmarshal(t.Status, &state)
	switch name {
	case "/settings":
		if arg != "" {
			return result, userError("Verwendung: /settings")
		}
		result.Models, err = models(ctx, b)
		if err != nil {
			return result, err
		}
		result.Limits = readLimits(ctx, b)
		result.Text = "Session-Einstellungen"
	case "/reasoning":
		list, e := models(ctx, b)
		if e != nil {
			return result, e
		}
		var options []reasoningOption
		for _, m := range list {
			if m.Model == t.Model {
				options = m.SupportedReasoningEfforts
			}
		}
		result.Reasoning = options
		if arg == "" {
			result.Text = "Reasoning: " + available(t.ReasoningEffort)
			return result, nil
		}
		if state.Type == "active" {
			return result, userError("Reasoning erst nach Abschluss oder /stop der laufenden Arbeit ändern.")
		}
		valid := false
		for _, o := range options {
			if o.ReasoningEffort == arg {
				valid = true
			}
		}
		if !valid {
			return result, userError("Diese Reasoning-Stufe wird vom aktuellen Modell nicht angeboten.")
		}
		result.Thread, err = changeSettings(ctx, b, t, map[string]any{"threadId": cmd.Thread, "effort": arg}, t.Model, arg)
		result.Text = "Reasoning übernommen: " + arg
	case "/status":
		if arg != "" {
			return result, userError("Verwendung: /status")
		}
		result.Text = fmt.Sprintf("Codex-Status\nSession: %s\nID: %s\nVerzeichnis: %s\nModell: %s\nReasoning: %s\nProvider: %s\nStatus: %s", t.Name, t.ID, t.Cwd, available(t.Model), available(t.ReasoningEffort), available(t.ModelProvider), state.Type)
		result.Limits = readLimits(ctx, b)
		if len(result.Limits) == 0 {
			result.Text += "\nKontolimits: derzeit nicht verfügbar"
		}
		for _, limit := range result.Limits {
			result.Text += formatWindow(limit.Name+" · primär", limit.Primary) + formatWindow(limit.Name+" · sekundär", limit.Secondary)
			if limit.Credits != nil {
				if limit.Credits.Unlimited {
					result.Text += "\nCredits: unbegrenzt"
				} else if limit.Credits.Balance != nil {
					result.Text += "\nCredits: " + *limit.Credits.Balance
				}
			}
		}

		result.Text += "\n\nLive-Daten aus Codex; Terminal-spezifische Statusfelder sind in Dock nicht verfügbar."
	case "/model":
		list, e := models(ctx, b)
		if e != nil {
			return result, e
		}
		if arg == "" {
			result.Models = list
			result.Text = "Aktuelles Modell: " + available(t.Model) + "\nModell auswählen:"
			return result, nil
		}
		if state.Type == "active" {
			return result, userError("Modellwechsel erst nach Abschluss oder /stop der laufenden Arbeit.")
		}
		found := false
		for _, m := range list {
			if m.Model == arg {
				found = true
				break
			}
		}
		if !found {
			return result, userError("Unbekanntes Modell. /model zeigt verfügbare Modelle.")
		}
		effort := t.ReasoningEffort
		for _, m := range list {
			if m.Model == arg {
				supported := false
				for _, o := range m.SupportedReasoningEfforts {
					if o.ReasoningEffort == effort {
						supported = true
					}
				}
				if !supported {
					effort = m.DefaultReasoningEffort
				}
			}
		}
		params := map[string]any{"threadId": cmd.Thread, "model": arg}
		if effort != "" {
			params["effort"] = effort
		}
		result.Thread, err = changeSettings(ctx, b, t, params, arg, effort)
		result.Text = "Modell übernommen: " + arg

	case "/rename":
		if t.Ephemeral {
			return result, userError("Temporäre Sessions können nicht dauerhaft umbenannt werden.")
		}
		if arg == "" || len(arg) > 200 {
			return result, userError("Verwendung: /rename NAME (maximal 200 Zeichen)")
		}
		_, err = b.Call(ctx, "thread/name/set", map[string]any{"threadId": cmd.Thread, "name": arg})
		if err == nil {
			t.Name = arg
			result.Text = "Session umbenannt: " + arg
		}
	case "/compact":
		if arg != "" {
			return result, userError("Verwendung: /compact")
		}
		if state.Type == "active" {
			return result, userError("Komprimieren erst nach Abschluss der laufenden Arbeit.")
		}
		_, err = b.Call(ctx, "thread/compact/start", map[string]any{"threadId": cmd.Thread})
		result.Text = "Komprimierung angefordert."
	case "/stop":
		if arg != "" {
			return result, userError("Verwendung: /stop")
		}
		raw, e := b.Call(ctx, "thread/turns/list", map[string]any{"threadId": cmd.Thread, "limit": 10, "itemsView": "summary", "sortDirection": "desc"})
		if e != nil {
			return result, e
		}
		var turns struct {
			Data []struct {
				ID     string `json:"id"`
				Status string `json:"status"`
			} `json:"data"`
		}
		if e = json.Unmarshal(raw, &turns); e != nil {
			return result, e
		}
		turn := ""
		for _, v := range turns.Data {
			if v.Status == "inProgress" {
				turn = v.ID
				break
			}
		}
		if turn == "" {
			result.Text = "Keine laufende Arbeit."
			return result, nil
		}
		_, err = b.Call(ctx, "turn/interrupt", map[string]any{"threadId": cmd.Thread, "turnId": turn})
		result.Text = "Unterbrechung angefordert."
	}
	return result, err
}

type rateWindow struct {
	UsedPercent        float64 `json:"usedPercent"`
	WindowDurationMins *int    `json:"windowDurationMins"`
	ResetsAt           *int64  `json:"resetsAt"`
}

func formatWindow(label string, w *rateWindow) string {
	if w == nil {
		return ""
	}
	duration := "Zeitraum nicht verfügbar"
	if w.WindowDurationMins != nil {
		minutes := *w.WindowDurationMins
		switch {
		case minutes == 10080:
			duration = "Wochenlimit"
		case minutes > 0 && minutes%60 == 0:
			duration = fmt.Sprintf("%d-Stunden-Limit", minutes/60)
		case minutes >= 60:
			duration = fmt.Sprintf("%d Std. %d Min.", minutes/60, minutes%60)
		case minutes > 0:
			duration = fmt.Sprintf("%d Min.", minutes)
		}
	}
	return fmt.Sprintf("\n%s (%s): %.0f %% genutzt", label, duration, w.UsedPercent)
}
func available(s string) string {
	if s == "" {
		return "nicht verfügbar"
	}
	return s
}

// Catalog values are the allowlist for both slash commands and Android menus.
type reasoningOption struct {
	ReasoningEffort string `json:"reasoningEffort"`
	Description     string `json:"description"`
}
type creditsSnapshot struct {
	Balance    *string `json:"balance"`
	HasCredits bool    `json:"hasCredits"`
	Unlimited  bool    `json:"unlimited"`
}
type limitOption struct {
	Credits   *creditsSnapshot `json:"credits,omitempty"`
	Name      string           `json:"name"`
	Primary   *rateWindow      `json:"primary"`
	Secondary *rateWindow      `json:"secondary"`
}

func readLimits(ctx context.Context, b Backend) []limitOption {
	raw, err := b.Call(ctx, "account/rateLimits/read", map[string]any{})
	if err != nil {
		return nil
	}
	return decodeLimits(raw)
}
func decodeLimits(raw json.RawMessage) []limitOption {
	type snapshot struct {
		Credits   *creditsSnapshot `json:"credits"`
		LimitName string           `json:"limitName"`
		Primary   *rateWindow      `json:"primary"`
		Secondary *rateWindow      `json:"secondary"`
	}
	var data struct {
		RateLimits snapshot            `json:"rateLimits"`
		Buckets    map[string]snapshot `json:"rateLimitsByLimitId"`
	}
	if json.Unmarshal(raw, &data) != nil {
		return nil
	}
	out := []limitOption{}
	if len(data.Buckets) > 0 {
		for id, s := range data.Buckets {
			if s.LimitName != "" {
				id = s.LimitName
			}
			if s.Primary != nil || s.Secondary != nil || s.Credits != nil {
				out = append(out, limitOption{Name: id, Primary: s.Primary, Secondary: s.Secondary, Credits: s.Credits})
			}
		}
	} else if data.RateLimits.Primary != nil || data.RateLimits.Secondary != nil || data.RateLimits.Credits != nil {
		out = append(out, limitOption{Name: "Codex", Primary: data.RateLimits.Primary, Secondary: data.RateLimits.Secondary, Credits: data.RateLimits.Credits})
	}
	hasCredits := false
	for _, limit := range out {
		if limit.Credits != nil {
			hasCredits = true
		}
	}
	if !hasCredits && data.RateLimits.Credits != nil {
		out = append(out, limitOption{Name: "Konto", Credits: data.RateLimits.Credits})
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })
	return out
}
func changeSettings(ctx context.Context, b Backend, t ThreadSummary, params map[string]any, model, effort string) (*ThreadSummary, error) {
	if _, err := b.Call(ctx, "thread/settings/update", params); err != nil {
		return nil, err
	}
	// An acknowledgement only means queued. Read the effective settings back.
	for i := 0; i < 20; i++ {
		updated, err := readThread(ctx, b, t.ID)
		if err != nil {
			return nil, err
		}
		if updated.Model == model && (effort == "" || updated.ReasoningEffort == effort) {
			return &updated, nil
		}
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-time.After(100 * time.Millisecond):
		}
	}
	return nil, userError("Änderung angefordert, aber noch nicht bestätigt. Aktuelle Einstellungen erneut laden.")
}
