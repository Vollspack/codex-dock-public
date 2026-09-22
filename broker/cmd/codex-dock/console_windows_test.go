//go:build windows

package main

import (
	"bufio"
	"codexdock/internal/childprocess"
	"context"
	"fmt"
	"os"
	"os/exec"
	"syscall"
	"testing"
	"time"
	"unsafe"

	"golang.org/x/sys/windows"
)

// Run in a separate console so this test never changes the user's terminal.
func TestConsoleInputWithWSL(t *testing.T) {
	if os.Getenv("DOCK_CONSOLE_TEST_CHILD") != "1" {
		if os.Getenv("DOCK_TEST_WSL") != "1" {
			t.Skip("set DOCK_TEST_WSL=1 on Windows with WSL installed")
		}
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		executable, err := os.Executable()
		if err != nil {
			t.Fatal(err)
		}
		cmd := exec.CommandContext(ctx, executable, "-test.run=^TestConsoleInputWithWSL$", "-test.v")
		cmd.Env = append(os.Environ(), "DOCK_CONSOLE_TEST_CHILD=1")
		cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: windows.CREATE_NEW_CONSOLE, HideWindow: true}
		out, err := cmd.CombinedOutput()
		if err != nil {
			t.Fatalf("isolated console test: %v\n%s", err, out)
		}
		t.Log(string(out))
		return
	}
	input, err := os.OpenFile("CONIN$", os.O_RDWR, 0)
	if err != nil {
		t.Fatal(err)
	}
	defer input.Close()
	previous := os.Stdin
	os.Stdin = input
	defer func() { os.Stdin = previous }()
	handle := windows.Handle(input.Fd())
	var original uint32
	if err := windows.GetConsoleMode(handle, &original); err != nil {
		t.Fatal(err)
	}
	// Reproduce a console left in raw input mode by a previous child.
	raw := (original | windows.ENABLE_VIRTUAL_TERMINAL_INPUT | windows.ENABLE_QUICK_EDIT_MODE | windows.ENABLE_EXTENDED_FLAGS) &^ (windows.ENABLE_LINE_INPUT | windows.ENABLE_ECHO_INPUT)
	if err := windows.SetConsoleMode(handle, raw); err != nil {
		t.Fatal(err)
	}
	restore, err := prepareConsole()
	if err != nil {
		t.Fatal(err)
	}
	defer restore()
	var mode uint32
	if err := windows.GetConsoleMode(handle, &mode); err != nil {
		t.Fatal(err)
	}
	if mode&windows.ENABLE_LINE_INPUT == 0 || mode&windows.ENABLE_ECHO_INPUT == 0 || mode&(windows.ENABLE_VIRTUAL_TERMINAL_INPUT|windows.ENABLE_QUICK_EDIT_MODE) != 0 {
		t.Fatalf("unexpected input mode: %#x", mode)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, "wsl.exe", "--exec", "sh", "-c", "printf 'ready\\n'; read -r line; printf '%s\\n' \"$line\"")
	childprocess.IsolateConsole(cmd)
	pipe, err := cmd.StdinPipe()
	if err != nil {
		t.Fatal(err)
	}
	defer pipe.Close()
	output, err := cmd.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	if err := cmd.Start(); err != nil {
		t.Fatal(err)
	}
	defer cmd.Process.Kill()
	reader := bufio.NewScanner(output)
	if !reader.Scan() || reader.Text() != "ready" {
		t.Fatal("WSL did not become ready")
	}
	var after uint32
	if err := windows.GetConsoleMode(handle, &after); err != nil || after != mode {
		t.Fatalf("WSL changed console mode: before=%#x after=%#x err=%v", mode, after, err)
	}
	// Real console key events must reach the broker while WSL waits on its pipe.
	type keyEvent struct {
		Type, Padding          uint16
		Down                   int32
		Repeat, VK, Scan, Char uint16
		Control                uint32
	}
	writeInput := windows.NewLazySystemDLL("kernel32.dll").NewProc("WriteConsoleInputW")
	for _, char := range "devices\r" {
		event := keyEvent{Type: 1, Down: 1, Repeat: 1, Char: uint16(char)}
		var written uint32
		ok, _, err := writeInput.Call(uintptr(handle), uintptr(unsafe.Pointer(&event)), 1, uintptr(unsafe.Pointer(&written)))
		if ok == 0 || written != 1 {
			t.Fatalf("inject console input: %v", err)
		}
	}
	line := make(chan string, 1)
	go func() {
		scanner := bufio.NewScanner(input)
		if scanner.Scan() {
			line <- scanner.Text()
		}
	}()
	select {
	case got := <-line:
		if got != "devices" {
			t.Fatalf("console input = %q", got)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("console input blocked while WSL was running")
	}
	if _, err := fmt.Fprintln(pipe, "pipe-ok"); err != nil {
		t.Fatal(err)
	}
	if !reader.Scan() || reader.Text() != "pipe-ok" {
		t.Fatal("WSL pipe transport failed")
	}
	if err := cmd.Wait(); err != nil {
		t.Fatal(err)
	}
	restore()
	if err := windows.GetConsoleMode(handle, &after); err != nil || after != raw {
		t.Fatalf("console mode not restored: %#x, %v", after, err)
	}
}
