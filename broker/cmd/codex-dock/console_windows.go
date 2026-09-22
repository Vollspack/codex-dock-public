//go:build windows

package main

import (
	"errors"
	"os"

	"golang.org/x/sys/windows"
)

func prepareConsole() (func(), error) {
	handle := windows.Handle(os.Stdin.Fd())
	var original uint32
	if err := windows.GetConsoleMode(handle, &original); err != nil {
		if errors.Is(err, windows.ERROR_INVALID_HANDLE) {
			return func() {}, nil // Redirected input remains supported.
		}
		return nil, err
	}
	mode := original | windows.ENABLE_LINE_INPUT | windows.ENABLE_ECHO_INPUT | windows.ENABLE_PROCESSED_INPUT | windows.ENABLE_EXTENDED_FLAGS
	mode &^= windows.ENABLE_VIRTUAL_TERMINAL_INPUT | windows.ENABLE_QUICK_EDIT_MODE
	if err := windows.SetConsoleMode(handle, mode); err != nil {
		return nil, err
	}
	return func() { _ = windows.SetConsoleMode(handle, original) }, nil
}
