package bridge

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"strings"
	"testing"
	"time"
)

func TestPathProbeReusesAssociationAndCancellationClosesIt(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	requests := make(chan struct{}, 3)
	finished := make(chan error, 1)
	go func() {
		c, err := listener.Accept()
		if err != nil {
			finished <- err
			return
		}
		defer c.Close()
		header := make([]byte, 40)
		if _, err = io.ReadFull(c, header); err != nil {
			finished <- err
			return
		}
		if header[37] != 4 {
			finished <- io.ErrUnexpectedEOF
			return
		}
		target := make([]byte, int(binary.BigEndian.Uint16(header[38:40]))+2)
		if _, err = io.ReadFull(c, target); err != nil {
			finished <- err
			return
		}
		if string(target[:len(target)-2]) != "1.1.1.1" || binary.BigEndian.Uint16(target[len(target)-2:]) != 53 {
			finished <- io.ErrUnexpectedEOF
			return
		}
		c.Write([]byte{0})
		for i := 0; i < 3; i++ {
			var size [2]byte
			if _, err = io.ReadFull(c, size[:]); err != nil {
				finished <- err
				return
			}
			b := make([]byte, binary.BigEndian.Uint16(size[:]))
			if _, err = io.ReadFull(c, b); err != nil {
				finished <- err
				return
			}
			requests <- struct{}{}
			if i == 2 {
				var one [1]byte
				_, err = c.Read(one[:])
				finished <- err
				return
			}
			b[2] |= 128
			b[7] = 1
			c.Write(append(size[:], b...))
		}
	}()
	p := &PathProbe{Transport: Transport{Address: listener.Addr().String(), Token: strings.Repeat("a", 32)}, Reflector: "1.1.1.1"}
	defer p.Close()
	for range 2 {
		if rtt, err := p.Query(context.Background()); err != nil || rtt < 0 {
			t.Fatal(rtt, err)
		}
		<-requests
	}
	ctx, cancel := context.WithTimeout(context.Background(), 50*time.Millisecond)
	defer cancel()
	if _, err := p.Query(ctx); err == nil {
		t.Fatal("stalled probe ignored deadline")
	}
	<-requests
	select {
	case err := <-finished:
		if err != io.EOF {
			t.Fatal("cancel did not close transport", err)
		}
	case <-time.After(time.Second):
		t.Fatal("probe connection leaked")
	}
	if _, err := p.Transport.DialContext(context.Background(), 4, "1.1.1.1", 53); err == nil {
		t.Fatal("ordinary application path exposed measurement channel")
	}
}
