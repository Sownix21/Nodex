package main

import (
	"encoding/base64"
	"fmt"
	"io"
	"strings"
	"sync"

	wailsruntime "github.com/wailsapp/wails/v2/pkg/runtime"
	"golang.org/x/crypto/ssh"
)

type PTYStartResult struct {
	Success   bool   `json:"success"`
	SessionID string `json:"sessionId"`
	Error     string `json:"error"`
}

type ptySession struct {
	id          string
	serverID    string
	serverName  string
	username    string
	containerID string
	session     *ssh.Session
	stdin       io.WriteCloser
	mu          sync.Mutex
	closed      bool
}

func (a *App) emitPTYData(sessionID string, raw []byte) {
	if a.ctx == nil || len(raw) == 0 {
		return
	}
	wailsruntime.EventsEmit(a.ctx, "pty:data", map[string]interface{}{
		"sessionId": sessionID,
		"data":      base64.StdEncoding.EncodeToString(raw),
	})
}

func (a *App) emitPTYExit(sessionID, reason string) {
	if a.ctx == nil {
		return
	}
	wailsruntime.EventsEmit(a.ctx, "pty:exit", map[string]interface{}{
		"sessionId": sessionID,
		"reason":    reason,
	})
}

func (a *App) StartPTY(serverID, containerID string, cols, rows int) PTYStartResult {
	cfg, ok := a.findServer(serverID)
	if !ok {
		return PTYStartResult{Success: false, Error: "server_not_found"}
	}
	containerID = strings.TrimSpace(containerID)
	if containerID != "" && !validContainerID.MatchString(containerID) {
		return PTYStartResult{Success: false, Error: "invalid container id"}
	}
	if cols < 20 {
		cols = 80
	}
	if rows < 5 {
		rows = 24
	}

	sid := "pty-" + newID()

	// Real SSH server PTY
	client, err := a.getClient(cfg)
	if err != nil {
		return PTYStartResult{Success: false, Error: err.Error()}
	}

	session, err := client.NewSession()
	if err != nil {
		// Stale SSH connection: drop cached client and retry once
		a.mu.Lock()
		if old, exists := a.clients[cfg.ID]; exists && old == client {
			_ = old.Close()
			delete(a.clients, cfg.ID)
		}
		a.mu.Unlock()

		client, err = a.getClient(cfg)
		if err != nil {
			return PTYStartResult{Success: false, Error: err.Error()}
		}
		session, err = client.NewSession()
		if err != nil {
			return PTYStartResult{Success: false, Error: err.Error()}
		}
	}

	modes := ssh.TerminalModes{
		ssh.ECHO:          1,
		ssh.TTY_OP_ISPEED: 14400,
		ssh.TTY_OP_OSPEED: 14400,
	}
	if err := session.RequestPty("xterm-256color", rows, cols, modes); err != nil {
		_ = session.Close()
		return PTYStartResult{Success: false, Error: fmt.Sprintf("request pty failed: %v", err)}
	}

	stdin, err := session.StdinPipe()
	if err != nil {
		_ = session.Close()
		return PTYStartResult{Success: false, Error: err.Error()}
	}
	stdout, err := session.StdoutPipe()
	if err != nil {
		_ = session.Close()
		return PTYStartResult{Success: false, Error: err.Error()}
	}
	stderr, err := session.StderrPipe()
	if err != nil {
		_ = session.Close()
		return PTYStartResult{Success: false, Error: err.Error()}
	}

	if containerID != "" {
		cmd := fmt.Sprintf(
			"if docker info >/dev/null 2>&1; then D=docker; else D='sudo docker'; fi; $D exec -it %s sh -c 'if command -v bash >/dev/null 2>&1; then exec bash; else exec sh; fi'",
			containerID,
		)
		if err := session.Start(cmd); err != nil {
			_ = session.Close()
			return PTYStartResult{Success: false, Error: fmt.Sprintf("docker exec failed: %v", err)}
		}
	} else {
		if err := session.Shell(); err != nil {
			_ = session.Close()
			return PTYStartResult{Success: false, Error: fmt.Sprintf("start shell failed: %v", err)}
		}
	}

	ps := &ptySession{
		id:          sid,
		serverID:    serverID,
		serverName:  cfg.Name,
		username:    cfg.Username,
		containerID: containerID,
		session:     session,
		stdin:       stdin,
	}

	a.ptyMu.Lock()
	a.ptySessions[sid] = ps
	a.ptyMu.Unlock()

	streamPipe := func(r io.Reader) {
		buf := make([]byte, 4096)
		for {
			n, rerr := r.Read(buf)
			if n > 0 {
				chunk := make([]byte, n)
				copy(chunk, buf[:n])
				a.emitPTYData(sid, chunk)
			}
			if rerr != nil {
				return
			}
		}
	}

	go streamPipe(stdout)
	go streamPipe(stderr)

	go func() {
		waitErr := session.Wait()
		a.ptyMu.Lock()
		delete(a.ptySessions, sid)
		a.ptyMu.Unlock()

		ps.mu.Lock()
		wasClosed := ps.closed
		ps.closed = true
		ps.mu.Unlock()

		if !wasClosed {
			reason := "Session closed"
			if waitErr != nil {
				reason = waitErr.Error()
			}
			a.emitPTYExit(sid, reason)
		}
	}()

	return PTYStartResult{Success: true, SessionID: sid}
}

func (a *App) WritePTY(sessionID, data string) error {
	a.ptyMu.Lock()
	ps, ok := a.ptySessions[sessionID]
	a.ptyMu.Unlock()
	if !ok || ps == nil {
		return fmt.Errorf("pty session not found")
	}

	ps.mu.Lock()
	defer ps.mu.Unlock()
	if ps.closed || ps.stdin == nil {
		return fmt.Errorf("pty session closed")
	}
	_, err := ps.stdin.Write([]byte(data))
	return err
}

func (a *App) ResizePTY(sessionID string, cols, rows int) error {
	if cols < 10 || rows < 3 {
		return nil
	}
	a.ptyMu.Lock()
	ps, ok := a.ptySessions[sessionID]
	a.ptyMu.Unlock()
	if !ok || ps == nil {
		return nil
	}
	ps.mu.Lock()
	defer ps.mu.Unlock()
	if ps.closed || ps.session == nil {
		return nil
	}
	return ps.session.WindowChange(rows, cols)
}

func (a *App) ClosePTY(sessionID string) {
	a.ptyMu.Lock()
	ps, ok := a.ptySessions[sessionID]
	if ok {
		delete(a.ptySessions, sessionID)
	}
	a.ptyMu.Unlock()
	if !ok || ps == nil {
		return
	}
	ps.mu.Lock()
	ps.closed = true
	if ps.stdin != nil {
		_ = ps.stdin.Close()
	}
	if ps.session != nil {
		_ = ps.session.Close()
	}
	ps.mu.Unlock()
}

func (a *App) closeAllPTY() {
	a.ptyMu.Lock()
	list := make([]*ptySession, 0, len(a.ptySessions))
	for id, ps := range a.ptySessions {
		list = append(list, ps)
		delete(a.ptySessions, id)
	}
	a.ptyMu.Unlock()

	for _, ps := range list {
		ps.mu.Lock()
		ps.closed = true
		if ps.stdin != nil {
			_ = ps.stdin.Close()
		}
		if ps.session != nil {
			_ = ps.session.Close()
		}
		ps.mu.Unlock()
	}
}
