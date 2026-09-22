package dock

import (
	"context"
	"encoding/json"
	"testing"
)

func TestNoticeScope(t *testing.T) {
	for _, m := range []string{"warning", "account/rateLimits/updated"} {
		if !forwardNotice(m, "", "", false) {
			t.Fatal("account notice lost")
		}
		if forwardNotice(m, "other", "selected", false) {
			t.Fatal("wrong thread leaked")
		}
		if forwardNotice(m, "", "selected", true) {
			t.Fatal("global request leaked")
		}
	}
	if forwardNotice("account/updated", "", "", false) || forwardNotice("item/completed", "", "selected", false) {
		t.Fatal("unrelated event allowed")
	}
	if !forwardNotice("warning", "selected", "selected", false) {
		t.Fatal("thread warning lost")
	}
}
func TestUsageResetCountAndLimits(t *testing.T) {
	b := &usageBackend{payload: `{"rateLimits":{"primary":{"usedPercent":95,"windowDurationMins":300}},"rateLimitResetCredits":{"availableCount":3,"credits":[]}}`}
	r, e := readUsageNotices(context.Background(), b)
	if e != nil {
		t.Fatal(e)
	}
	raw, _ := json.Marshal(r)
	var v struct {
		Resets int           `json:"availableResets"`
		Limits []limitOption `json:"limits"`
	}
	json.Unmarshal(raw, &v)
	if v.Resets != 3 || len(v.Limits) != 1 {
		t.Fatal("reset count or limits missing")
	}
	b.payload = `{"rateLimits":{}}`
	r, e = readUsageNotices(context.Background(), b)
	if e != nil {
		t.Fatal(e)
	}
	if _, ok := r.(map[string]any)["availableResets"]; ok {
		t.Fatal("unknown resets invented")
	}
}
