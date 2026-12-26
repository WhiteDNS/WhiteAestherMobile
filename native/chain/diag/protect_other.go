//go:build !android || !cgo

package main

func diagSocketProtector(_ bool) func(fd uintptr) error {
	return nil
}
