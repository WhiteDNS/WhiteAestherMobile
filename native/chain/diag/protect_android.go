//go:build android && cgo

package main

func diagSocketProtector(enabled bool) func(fd uintptr) error {
	if !enabled {
		return nil
	}
	return func(fd uintptr) error {
		protect(nil, int(fd))
		return nil
	}
}
