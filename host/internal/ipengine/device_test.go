package ipengine

import (
	"context"
	"encoding/binary"
	"errors"
	"github.com/CanKaya4/pdanetnobetci1/host/internal/bridge"
	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"io"
	"net"
	"strings"
	"sync"
	"testing"
	"time"
)

type congestedDevice struct {
	closed chan struct{}
	once   sync.Once
	writes int
	fatal  error
}

func (d *congestedDevice) ReadPacket(ctx context.Context) ([]byte, error) {
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-d.closed:
		return nil, io.EOF
	}
}
func (d *congestedDevice) WritePacket(_ context.Context, _ []byte) error {
	d.writes++
	if d.writes == 1 || d.writes == 3 || d.writes == 4 {
		return ErrPacketDropped
	}
	if d.writes == 2 || d.writes == 5 {
		return nil
	}
	return d.fatal
}
func (d *congestedDevice) Close() error { d.once.Do(func() { close(d.closed) }); return nil }

func TestDeviceCongestionKeepsPumpAliveButFatalErrorStopsIt(t *testing.T) {
	e, err := New(Config{Transport: bridge.Transport{Address: "127.0.0.1:1", Token: strings.Repeat("a", 32)}})
	if err != nil {
		t.Fatal(err)
	}
	defer e.Close()
	for i := 0; i < 4; i++ {
		packet := stack.NewPacketBuffer(stack.PacketBufferOptions{Payload: buffer.MakeWithData(ipv4Packet())})
		var packets stack.PacketBufferList
		packets.PushBack(packet)
		if _, err := e.link.WritePackets(packets); err != nil {
			t.Fatal(err)
		}
		packet.DecRef()
	}
	fatal := errors.New("device removed")
	d := &congestedDevice{closed: make(chan struct{}), fatal: fatal}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	if err := e.Run(ctx, d); !errors.Is(err, fatal) {
		t.Fatalf("expected device removal, got %v", err)
	}
	if d.writes != 6 || e.Counters().DeviceDrops != 1 {
		t.Fatalf("congestion stopped pump: writes=%d counters=%+v", d.writes, e.Counters())
	}
}

func TestFramedPacketDeviceBoundaries(t *testing.T) {
	a, b := net.Pipe()
	defer a.Close()
	defer b.Close()
	sender := &FramedDevice{Stream: a}
	receiver := &FramedDevice{Stream: b}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	payload := ipv4Packet()
	done := make(chan error, 1)
	go func() { done <- sender.WritePacket(ctx, payload) }()
	got, err := receiver.ReadPacket(ctx)
	if err != nil || string(got) != string(payload) {
		t.Fatalf("frame mismatch %v", err)
	}
	if err = <-done; err != nil {
		t.Fatal(err)
	}
}
func TestPacketPumpCancellationAndParentCrash(t *testing.T) {
	for _, mode := range []string{"cancel", "parent-eof", "truncated-packet"} {
		t.Run(mode, func(t *testing.T) {
			e, err := New(Config{Transport: bridge.Transport{Address: "127.0.0.1:1", Token: strings.Repeat("a", 32)}})
			if err != nil {
				t.Fatal(err)
			}
			a, b := net.Pipe()
			defer b.Close()
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			done := make(chan error, 1)
			go func() { done <- e.Run(ctx, &FramedDevice{Stream: a}) }()
			switch mode {
			case "cancel":
				cancel()
			case "parent-eof":
				b.Close()
			case "truncated-packet":
				go func() {
					var size [2]byte
					binary.BigEndian.PutUint16(size[:], 40)
					b.Write(size[:])
					b.Write([]byte{1, 2})
					b.Close()
				}()
			}
			select {
			case <-done:
			case <-time.After(time.Second):
				t.Fatal("packet pump or flow goroutine leaked")
			}
			if e.Counters().Active != 0 {
				t.Fatal("flow state survived teardown")
			}
			if err = e.Close(); err != nil {
				t.Fatal(err)
			}
		})
	}
}
func TestInvalidPacketFrameRefused(t *testing.T) {
	a, b := net.Pipe()
	defer a.Close()
	defer b.Close()
	go func() { b.Write([]byte{0, 1, 0}); b.Close() }()
	_, err := (&FramedDevice{Stream: a}).ReadPacket(context.Background())
	if err == nil || err == io.EOF {
		t.Fatal("short frame should be rejected explicitly")
	}
}
