package main

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/rsa"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"testing"

	"golang.org/x/crypto/ssh"
	"golang.org/x/crypto/ssh/knownhosts"
)

// A host can have multiple legitimate keys. A saved RSA pin must still work
// when the server also offers Ed25519 and negotiates RSA SHA-2 signatures.
func TestConnectPrefersSavedHostKey(t *testing.T) {
	root := t.TempDir()
	for _, key := range []string{"APPDATA", "HOME", "USERPROFILE", "XDG_CONFIG_HOME"} {
		t.Setenv(key, root)
	}
	rsaKey, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	rsaSigner, err := ssh.NewSignerFromKey(rsaKey)
	if err != nil {
		t.Fatal(err)
	}
	_, edKey, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	edSigner, err := ssh.NewSignerFromKey(edKey)
	if err != nil {
		t.Fatal(err)
	}
	conf := &ssh.ServerConfig{NoClientAuth: true}
	conf.AddHostKey(edSigner)
	conf.AddHostKey(rsaSigner)
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			go func() {
				defer conn.Close()
				c, _, _, err := ssh.NewServerConn(conn, conf)
				if err == nil {
					c.Close()
				}
			}()
		}
	}()
	addr := listener.Addr().String()
	dir, err := getVaultDir()
	if err != nil {
		t.Fatal(err)
	}
	line := knownhosts.Line([]string{addr}, rsaSigner.PublicKey())
	if err = os.WriteFile(filepath.Join(dir, "known_hosts"), []byte(line+"\n"), 0600); err != nil {
		t.Fatal(err)
	}
	host, port, _ := net.SplitHostPort(addr)
	p, _ := strconv.Atoi(port)
	client, err := dialSSH(ServerConfig{Host: host, Port: p, Username: "nodex"})
	if err != nil {
		t.Fatal(err)
	}
	client.Close()
	if err := verifyHostKey("", addr, listener.Addr(), edSigner.PublicKey()); err == nil {
		t.Fatal("unexpected host key accepted")
	}
	if err := verifyHostKey(ssh.FingerprintSHA256(rsaSigner.PublicKey()), addr, listener.Addr(), edSigner.PublicKey()); err == nil {
		t.Fatal("incorrect explicit fingerprint accepted")
	}
	if err := verifyHostKey(ssh.FingerprintSHA256(edSigner.PublicKey()), addr, listener.Addr(), edSigner.PublicKey()); err != nil {
		t.Fatal(err)
	}
}

func TestCPUUsesDeltasAndExcludesGuest(t *testing.T) {
	app := NewApp()
	first := app.parseMetrics("one", "===CPU===\ncpu 100 0 50 850 0 0 0 0 20 0")
	if first.CPUReady {
		t.Fatal("first sample must establish a baseline")
	}
	next := app.parseMetrics("one", "===CPU===\ncpu 125 0 75 900 0 0 0 0 40 0")
	if !next.CPUReady || next.CPUPercent != 50 {
		t.Fatalf("want 50%% CPU, got %+v", next)
	}
	reset := app.parseMetrics("one", "===CPU===\ncpu 1 0 1 10 0 0 0 0 0 0")
	if reset.CPUReady {
		t.Fatal("counter reset treated as measured CPU")
	}
}
