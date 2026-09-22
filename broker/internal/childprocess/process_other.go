//go:build !windows

package childprocess

import "os/exec"

func IsolateConsole(cmd *exec.Cmd) {}
