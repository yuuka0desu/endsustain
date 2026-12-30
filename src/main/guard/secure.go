package main

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"io"
	"os"
)

const (
	ledgerKeyEnv   = "ENDSUSTAIN_LEDGER_KEYS"
	requestFrame   = 0x45530201 // 'ES', version 1, JVM -> Go
	replyFrame     = 0x45530202 // 'ES', version 1, Go -> JVM
	maxLedgerBytes = 65536
)

var errLedgerFrame = errors.New("invalid ledger frame")

// Keep run's application protocol independent of the authenticated record layer.
func secureRun(in io.Reader, out io.Writer, storage ...*journal) error {
	requests, replies, err := ledgerSession()
	if err != nil {
		return err
	}
	return run(&ledgerInput{src: in, frames: requests}, &ledgerOutput{dst: out, frames: replies}, storage...)
}

func ledgerSession() (*ledgerFrames, *ledgerFrames, error) {
	encoded := os.Getenv(ledgerKeyEnv)
	if err := os.Unsetenv(ledgerKeyEnv); err != nil || len(encoded) != base64.StdEncoding.EncodedLen(64) {
		return nil, nil, errors.New("missing ledger session")
	}
	keys, err := base64.StdEncoding.Strict().DecodeString(encoded)
	defer clear(keys)
	if err != nil || len(keys) != 64 || bytes.Equal(keys[:32], keys[32:]) {
		return nil, nil, errors.New("invalid ledger session")
	}
	requests, err := newLedgerFrames(keys[:32], requestFrame, binary.Size(request{}))
	if err != nil {
		return nil, nil, err
	}
	replies, err := newLedgerFrames(keys[32:], replyFrame, binary.Size(reply{}))
	return requests, replies, err
}

type ledgerFrames struct {
	gcm       cipher.AEAD
	direction uint32
	size      int
	sequence  uint64
}

func newLedgerFrames(key []byte, direction uint32, size int) (*ledgerFrames, error) {
	if len(key) != 32 || size <= 0 || size > maxLedgerBytes {
		return nil, errLedgerFrame
	}
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return &ledgerFrames{gcm: gcm, direction: direction, size: size}, nil
}

// The 16-byte header is AAD. Its first 12 bytes are the per-direction nonce.
func (f *ledgerFrames) nextHeader() ([16]byte, error) {
	var header [16]byte
	if f.sequence >= 0xffff_ffff {
		return header, errLedgerFrame
	}
	f.sequence++
	binary.BigEndian.PutUint32(header[:], f.direction)
	binary.BigEndian.PutUint64(header[4:], f.sequence)
	binary.BigEndian.PutUint32(header[12:], uint32(f.size))
	return header, nil
}

type ledgerInput struct {
	src     io.Reader
	frames  *ledgerFrames
	pending []byte
}

func (r *ledgerInput) Read(p []byte) (int, error) {
	if len(p) == 0 {
		return 0, nil
	}
	if len(r.pending) == 0 {
		var header [16]byte
		if _, err := io.ReadFull(r.src, header[:]); err != nil {
			return 0, err // Only EOF between frames is a normal shutdown.
		}
		expected, err := r.frames.nextHeader()
		if err != nil || header != expected {
			return 0, errLedgerFrame
		}
		gcm := r.frames.gcm
		body := make([]byte, r.frames.size+gcm.Overhead())
		if _, err := io.ReadFull(r.src, body); err != nil {
			if err == io.EOF {
				err = io.ErrUnexpectedEOF
			}
			return 0, err
		}
		plain, err := gcm.Open(body[:0], header[:12], body, header[:])
		if err != nil {
			return 0, errLedgerFrame
		}
		r.pending = plain
	}
	n := copy(p, r.pending)
	r.pending = r.pending[n:]
	return n, nil
}

type ledgerOutput struct {
	dst    io.Writer
	frames *ledgerFrames
}

func (w *ledgerOutput) Write(p []byte) (int, error) {
	if len(p) != w.frames.size {
		return 0, errLedgerFrame
	}
	header, err := w.frames.nextHeader()
	if err != nil {
		return 0, err
	}
	gcm := w.frames.gcm
	frame := make([]byte, len(header), len(header)+len(p)+gcm.Overhead())
	copy(frame, header[:])
	frame = gcm.Seal(frame, header[:12], p, header[:])
	n, err := w.dst.Write(frame)
	if err != nil {
		return 0, err
	}
	if n != len(frame) {
		return 0, io.ErrShortWrite
	}
	return len(p), nil
}
