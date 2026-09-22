package dock

import (
	"context"
	"encoding/json"
)

// Only explicitly public account notices may bypass the session filter, never requests.
func forwardNotice(method, thread, selected string, request bool) bool {
	if !request && thread == "" && (method == "account/rateLimits/updated" || method == "warning") {
		return true
	}
	return thread != "" && thread == selected
}
func readUsageNotices(ctx context.Context, b Backend) (any, error) {
	raw, err := b.Call(ctx, "account/rateLimits/read", map[string]any{})
	if err != nil {
		return nil, err
	}
	var v struct {
		Reset *struct {
			AvailableCount int64 `json:"availableCount"`
		} `json:"rateLimitResetCredits"`
	}
	if err = json.Unmarshal(raw, &v); err != nil {
		return nil, err
	}
	result := map[string]any{"limits": decodeLimits(raw)}
	if v.Reset != nil && v.Reset.AvailableCount >= 0 {
		result["availableResets"] = v.Reset.AvailableCount
	}
	return result, nil
}
