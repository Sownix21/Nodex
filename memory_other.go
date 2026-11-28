//go:build !windows

package main

import (
	"runtime/debug"
	"sync"
	"time"
)

var (
	trimMu   sync.Mutex
	lastTrim time.Time
)

func initMemoryProfile() {
	debug.SetGCPercent(75)
	debug.SetMemoryLimit(48 << 20)
}

func trimProcessMemory() {
	trimMu.Lock()
	if time.Since(lastTrim) < 2*time.Second {
		trimMu.Unlock()
		return
	}
	lastTrim = time.Now()
	trimMu.Unlock()

	debug.FreeOSMemory()
}
