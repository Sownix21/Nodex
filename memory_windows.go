//go:build windows

package main

import (
	"runtime/debug"
	"sync"
	"time"

	"golang.org/x/sys/windows"
)

var (
	psapiDLL            = windows.NewLazySystemDLL("psapi.dll")
	procEmptyWorkingSet = psapiDLL.NewProc("EmptyWorkingSet")
	trimMu              sync.Mutex
	lastTrim            time.Time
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
	_, _, _ = procEmptyWorkingSet.Call(uintptr(windows.CurrentProcess()))
}
