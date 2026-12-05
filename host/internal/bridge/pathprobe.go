package bridge

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"sync"
	"time"
)

var PathReflectors = [2]string{"1.1.1.1", "8.8.8.8"}
var ErrPathTimeout = errors.New("cellular path probe timed out")

// PathProbe reuses an authenticated USB association and a cellular UDP socket.
// No Windows resolver or OS route fallback is involved. Each instance has one
// caller; Close must be called after its last Query, whose context unblocks IO.
type PathProbe struct {
	Transport Transport
	Reflector string
	conn      net.Conn
}

func (p *PathProbe) Close() {
	if p.conn != nil {
		p.conn.Close()
		p.conn = nil
	}
}

func (p *PathProbe) Query(ctx context.Context) (time.Duration, error) {
	ctx, cancel := context.WithTimeout(ctx, 950*time.Millisecond)
	defer cancel()
	if p.conn == nil {
		c, err := p.Transport.dialContext(ctx, 4, p.Reflector, 53)
		if err != nil {
			return 0, err
		}
		p.conn = c
	}
	c := p.conn
	stop := context.AfterFunc(ctx, func() { c.Close() })
	defer stop()
	deadline, _ := ctx.Deadline()
	c.SetDeadline(deadline)
	query := []byte{0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 3, 'c', 'o', 'm', 0, 0, 1, 0, 1}
	if _, err := rand.Read(query[:2]); err != nil {
		return 0, err
	}
	start := time.Now()
	err := writeProbe(c, query)
	if err != nil {
		if !errors.Is(err, ErrPathTimeout) {
			p.Close()
			var timeout net.Error
			if errors.As(err, &timeout) && timeout.Timeout() && ctx.Err() != context.Canceled {
				err = ErrPathTimeout
			}
		}
		return 0, err
	}
	return time.Since(start), nil
}

func writeProbe(c net.Conn, query []byte) error {
	frame := binary.BigEndian.AppendUint16(nil, uint16(len(query)))
	frame = append(frame, query...)
	if n, err := c.Write(frame); err != nil {
		return err
	} else if n != len(frame) {
		return io.ErrShortWrite
	}
	var length [2]byte
	if _, err := io.ReadFull(c, length[:]); err != nil {
		return err
	}
	n := int(binary.BigEndian.Uint16(length[:]))
	if n == 0 {
		return ErrPathTimeout
	}
	if n < len(query) || n > 1500 {
		return errors.New("invalid path probe response size")
	}
	reply := make([]byte, n)
	if _, err := io.ReadFull(c, reply); err != nil {
		return err
	}
	if reply[0] != query[0] || reply[1] != query[1] || reply[2]&128 == 0 || reply[3]&15 != 0 ||
		binary.BigEndian.Uint16(reply[6:8]) == 0 || !bytes.Equal(reply[12:len(query)], query[12:]) {
		return errors.New("invalid path probe reply")
	}
	return nil
}

type PathResult struct {
	Reflector string
	RTT       time.Duration
	OK        bool
	TimedOut  bool
}

func ProbeRound(ctx context.Context, probes [2]*PathProbe) [2]PathResult {
	var wg sync.WaitGroup
	var results [2]PathResult
	for i, p := range probes {
		wg.Add(1)
		go func(i int, p *PathProbe) {
			defer wg.Done()
			rtt, err := p.Query(ctx)
			results[i] = PathResult{p.Reflector, rtt, err == nil, errors.Is(err, ErrPathTimeout)}
		}(i, p)
	}
	wg.Wait()
	return results
}
