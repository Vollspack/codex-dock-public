//go:build windows

package childprocess

import (
	"os/exec"
	"syscall"

	"golang.org/x/sys/windows"
)

// IsolateConsole keeps background WSL processes away from the broker's console.
// Redirecting stdin alone does not prevent a child from opening CONIN$.
func IsolateConsole(cmd *exec.Cmd) {
	if cmd.SysProcAttr == nil {
		cmd.SysProcAttr = &syscall.SysProcAttr{}
	}
	cmd.SysProcAttr.CreationFlags |= windows.CREATE_NO_WINDOW
}
