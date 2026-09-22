package workspaces

import (
	"bytes"
	"codexdock/internal/childprocess"
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"os/exec"
)

//go:embed manage.py
var program string

type Request struct {
	Action     string `json:"action"`
	Mode       string `json:"mode,omitempty"`
	Cwd        string `json:"cwd,omitempty"`
	Name       string `json:"name,omitempty"`
	Repository string `json:"repository,omitempty"`
	BaseBranch string `json:"baseBranch,omitempty"`
	Branch     string `json:"branch,omitempty"`
}
type Manager func(context.Context, Request) (json.RawMessage, error)

// Arguments are fixed by the broker. All user input travels as JSON on stdin.
func CommandManager(command []string, root string) Manager {
	return func(ctx context.Context, q Request) (json.RawMessage, error) {
		if len(command) == 0 {
			return nil, errors.New("workspace helper unavailable")
		}
		input, err := json.Marshal(q)
		if err != nil {
			return nil, err
		}
		args := append(append([]string{}, command[1:]...), "-c", program, root)
		cmd := exec.CommandContext(ctx, command[0], args...)
		childprocess.IsolateConsole(cmd)
		cmd.Stdin = bytes.NewReader(input)
		output, err := cmd.Output()
		if err != nil {
			return nil, errors.New("WSL-Ordnerprüfung fehlgeschlagen; nichts automatisch wiederholen")
		}
		var result struct {
			Error string `json:"error"`
		}
		if json.Unmarshal(output, &result) != nil {
			return nil, errors.New("invalid workspace response")
		}
		if result.Error != "" {
			return nil, errors.New(result.Error)
		}
		return json.RawMessage(output), nil
	}
}
