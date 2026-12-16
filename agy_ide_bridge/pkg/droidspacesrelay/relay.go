// Package droidspacesrelay forwards the container's loopback Jarvis endpoint to
// the selected Android NAT gateway. It never exposes a container network port.
package droidspacesrelay

import (
	"fmt"
	"io"
	"net"
	"strconv"
	"sync"
	"time"
)

type Relay struct {
	listener net.Listener
}

func Start(target string) (*Relay, error) {
	host, port, err := net.SplitHostPort(target)
	if err != nil {
		return nil, fmt.Errorf("invalid Android Jarvis gateway: %w", err)
	}
	ip := net.ParseIP(host)
	n, err := strconv.Atoi(port)
	if ip == nil || ip.To4() == nil || !ip.IsPrivate() || err != nil || n < 1024 || n > 65535 {
		return nil, fmt.Errorf("Android Jarvis gateway must be a private IPv4 address and an unprivileged port")
	}
	listener, err := net.Listen("tcp4", net.JoinHostPort("127.0.0.1", port))
	if err != nil {
		return nil, fmt.Errorf("listen on container Jarvis loopback: %w", err)
	}
	return serve(listener, target), nil
}

func serve(listener net.Listener, target string) *Relay {
	r := &Relay{listener: listener}
	slots := make(chan struct{}, 32)
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			select {
			case slots <- struct{}{}:
				go func() {
					defer func() { <-slots }()
					defer conn.Close()
					upstream, err := net.DialTimeout("tcp4", target, 5*time.Second)
					if err != nil {
						return
					}
					defer upstream.Close()
					var wg sync.WaitGroup
					wg.Add(2)
					copyHalf := func(dst, src net.Conn) {
						defer wg.Done()
						_, _ = io.Copy(dst, src)
						if tcp, ok := dst.(*net.TCPConn); ok {
							_ = tcp.CloseWrite()
						}
					}
					go copyHalf(upstream, conn)
					go copyHalf(conn, upstream)
					wg.Wait()
				}()
			default:
				_ = conn.Close()
			}
		}
	}()
	return r
}

func (r *Relay) Close() error { return r.listener.Close() }
