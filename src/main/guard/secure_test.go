package main

import (
	"bytes"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"io"
	"os"
	"testing"
	"testing/iotest"
)

// The test peer plays the JVM; each test gets a fresh session.
func ledgerPeer(t *testing.T, in io.Reader, out io.Writer) (*ledgerInput, *ledgerOutput) {
	t.Helper()
	var keys [64]byte
	if _, err := rand.Read(keys[:]); err != nil {
		t.Fatal(err)
	}
	t.Setenv(ledgerKeyEnv, base64.StdEncoding.EncodeToString(keys[:]))
	requests, err := newLedgerFrames(keys[:32], requestFrame, binary.Size(request{}))
	if err != nil {
		t.Fatal(err)
	}
	replies, err := newLedgerFrames(keys[32:], replyFrame, binary.Size(reply{}))
	if err != nil {
		t.Fatal(err)
	}
	return &ledgerInput{src: in, frames: replies}, &ledgerOutput{dst: out, frames: requests}
}

func TestSecureRun(t *testing.T) {
	var requests, replies, plain, want bytes.Buffer
	reader, writer := ledgerPeer(t, iotest.OneByteReader(&replies), &requests)
	q := fightRequest(50)
	q.Amount = 5
	for i, op := range []byte{open, observe, check, release} {
		q.Sequence, q.Op, q.Token = uint64(i+1), op, testID()
		if err := binary.Write(&plain, binary.BigEndian, q); err != nil {
			t.Fatal(err)
		}
		if err := binary.Write(writer, binary.BigEndian, q); err != nil {
			t.Fatal(err)
		}
	}
	if bytes.Contains(requests.Bytes(), plain.Bytes()[:binary.Size(request{})]) {
		t.Fatal("plaintext OPEN on wire")
	}
	if err := run(&plain, &want); err != io.EOF {
		t.Fatal(err)
	}
	decoded := bytes.NewReader(want.Bytes())
	for i := uint64(1); i <= 4; i++ {
		var r reply
		if err := binary.Read(decoded, binary.BigEndian, &r); err != nil || r.Sequence != i || r.Result != allowed || r.Stage != -1 {
			t.Fatalf("unexpected plain response %d: %+v, err=%v", i, r, err)
		}
	}
	if err := secureRun(iotest.OneByteReader(&requests), &replies); err != io.EOF {
		t.Fatal(err)
	}
	if _, ok := os.LookupEnv(ledgerKeyEnv); ok {
		t.Fatal("session environment retained")
	}
	if bytes.Contains(replies.Bytes(), want.Bytes()[:binary.Size(reply{})]) {
		t.Fatal("plaintext reply on wire")
	}
	got, err := io.ReadAll(reader)
	if err != nil || !bytes.Equal(got, want.Bytes()) {
		t.Fatalf("encrypted exchange differs from run: %v", err)
	}
}

func TestSecureSessionRequired(t *testing.T) {
	for _, encoded := range []string{"", "invalid", base64.StdEncoding.EncodeToString(make([]byte, 64))} {
		t.Setenv(ledgerKeyEnv, encoded)
		var out bytes.Buffer
		err := secureRun(bytes.NewReader(nil), &out)
		if err == nil || err == io.EOF || out.Len() != 0 {
			t.Fatal("accepted invalid session")
		}
	}
}

func TestSecureRejectInvalidRequest(t *testing.T) {
	for _, name := range []string{"plaintext", "direction", "sequence", "length", "body", "tag", "partialHeader", "noBody", "partialBody", "replay", "otherSession"} {
		t.Run(name, func(t *testing.T) {
			var requests, replies bytes.Buffer
			_, writer := ledgerPeer(t, &replies, &requests)
			q := fightRequest(50)
			q.Sequence = 1
			if err := binary.Write(writer, binary.BigEndian, q); err != nil {
				t.Fatal(err)
			}
			frame := requests.Bytes()
			want := 0
			switch name {
			case "plaintext":
				requests.Reset()
				if err := binary.Write(&requests, binary.BigEndian, q); err != nil {
					t.Fatal(err)
				}
				frame = requests.Bytes()
			case "direction":
				binary.BigEndian.PutUint32(frame, replyFrame)
			case "sequence":
				binary.BigEndian.PutUint64(frame[4:], 2)
			case "length":
				binary.BigEndian.PutUint32(frame[12:], 0xffffffff)
			case "body":
				frame[16] ^= 1
			case "tag":
				frame[len(frame)-1] ^= 1
			case "partialHeader":
				frame = frame[:15]
			case "noBody":
				frame = frame[:16]
			case "partialBody":
				frame = frame[:len(frame)-1]
			case "replay":
				frame = bytes.Repeat(frame, 2)
				want = 16 + binary.Size(reply{}) + 16 // only the first request is applied
			case "otherSession":
				ledgerPeer(t, &replies, io.Discard)
			}
			err := secureRun(bytes.NewReader(frame), &replies)
			if err == nil || err == io.EOF || replies.Len() != want {
				t.Fatalf("err=%v, reply bytes=%d, want %d", err, replies.Len(), want)
			}
		})
	}
}

func TestSecureRejectTamperedReply(t *testing.T) {
	var requests, replies bytes.Buffer
	reader, writer := ledgerPeer(t, &replies, &requests)
	q := fightRequest(50)
	q.Sequence, q.Op = 1, release
	if err := binary.Write(writer, binary.BigEndian, q); err != nil {
		t.Fatal(err)
	}
	if err := secureRun(&requests, &replies); err != io.EOF {
		t.Fatal(err)
	}
	replies.Bytes()[16] ^= 1
	if data, err := io.ReadAll(reader); err == nil || len(data) != 0 {
		t.Fatal("unauthenticated reply exposed")
	}
}

func TestSecureSequenceLimit(t *testing.T) {
	var frames ledgerFrames
	frames.sequence = 0xffff_fffe
	if _, err := frames.nextHeader(); err != nil {
		t.Fatal(err)
	}
	if _, err := frames.nextHeader(); err == nil {
		t.Fatal("session continued beyond frame limit")
	}
}
