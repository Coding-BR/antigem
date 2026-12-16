package droidspacesrelay

import (
	"bytes"
	"io"
	"net"
	"strconv"
	"testing"
	"time"
)

func TestRejectInvalidTargets(t *testing.T) {
	for _, target := range []string{"localhost:8768", "127.0.0.1:8768", "0.0.0.0:8768", "8.8.8.8:8768", "172.28.0.1:80", "172.28.0.1:65536", "missing-port"} {
		if r, err := Start(target); err == nil {
			r.Close()
			t.Errorf("accepted %q", target)
		}
	}
}

func TestRejectOccupiedLoopbackPort(t *testing.T) {
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	port := l.Addr().(*net.TCPAddr).Port
	if port < 1024 {
		t.Skip("privileged port")
	}
	if r, err := Start(net.JoinHostPort("172.28.0.1", fmtPort(port))); err == nil {
		r.Close()
		t.Fatal("expected occupied port error")
	}
}

func fmtPort(port int) string { return strconv.Itoa(port) }

func TestRelayPreservesBytesAndHalfClose(t *testing.T) {
	upstream, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer upstream.Close()
	done := make(chan error, 1)
	go func() {
		c, err := upstream.Accept()
		if err != nil {
			done <- err
			return
		}
		defer c.Close()
		_ = c.SetDeadline(time.Now().Add(5 * time.Second))
		b, err := io.ReadAll(c)
		if err == nil {
			_, err = c.Write(b)
		}
		done <- err
	}()
	local, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	relay := serve(local, upstream.Addr().String())
	defer relay.Close()
	conn, err := net.Dial("tcp4", local.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	data := bytes.Repeat([]byte{0, 1, 255, 42}, 256*1024)
	if _, err := conn.Write(data); err != nil {
		t.Fatal(err)
	}
	if err := conn.(*net.TCPConn).CloseWrite(); err != nil {
		t.Fatal(err)
	}
	got, err := io.ReadAll(conn)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, data) {
		t.Fatalf("received %d bytes, want %d", len(got), len(data))
	}
	if err := <-done; err != nil {
		t.Fatal(err)
	}
}
