//go:build !windows

package main

func prepareConsole() (func(), error) { return func() {}, nil }
