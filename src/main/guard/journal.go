package main

import (
	"bufio"
	"bytes"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"hash/crc32"
	"io"
	"os"
	"path/filepath"
)

// The world is exclusively owned by the Minecraft server. A second, small
// append-only index outside the directory detects missing whole records too.
// Neither file is a security boundary against writers with the same privileges.
const format = "ES-LEDGER-2\n"

var corrupt = errors.New("ledger needs review: missing, truncated or inconsistent records")

type snapshot struct {
	Encounter key
	Fight     encounter
}
type journal struct {
	world     *world
	log, mark *os.File
	offset    int64
}

func (j *journal) close() {
	if j.log != nil {
		j.log.Close()
	}
	if j.mark != nil {
		j.mark.Close()
	}
}
func openJournal(root string) (*journal, error) {
	dir := filepath.Join(root, "endsustain-ledger")
	err := os.Mkdir(dir, 0700)
	fresh := err == nil
	if !fresh && !os.IsExist(err) {
		return nil, err
	}
	flags := os.O_RDWR | os.O_APPEND
	if fresh {
		flags |= os.O_CREATE | os.O_EXCL
	}
	j := &journal{world: newWorld()}
	ok := false
	defer func() {
		if !ok {
			j.close()
		}
	}()
	if j.mark, err = os.OpenFile(filepath.Join(root, "endsustain-ledger.idx"), flags, 0600); err != nil {
		return nil, err
	}
	if j.log, err = os.OpenFile(filepath.Join(dir, "events.v2"), flags, 0600); err != nil {
		return nil, err
	}
	if fresh {
		for _, file := range []*os.File{j.mark, j.log} {
			if _, err = file.WriteString(format); err != nil {
				return nil, err
			}
			if err = file.Sync(); err != nil {
				return nil, err
			}
		}
		j.offset = int64(len(format))
	} else if err = j.recover(); err != nil {
		return nil, err
	}
	j.world.persist = j.append
	ok = true
	return j, nil
}
func watermark(pos int64, body []byte) [12]byte {
	var b [12]byte
	binary.BigEndian.PutUint64(b[:], uint64(pos))
	binary.BigEndian.PutUint32(b[8:], crc32.ChecksumIEEE(body))
	return b
}
func (j *journal) recover() error {
	log, index := bufio.NewReader(j.log), bufio.NewReader(j.mark)
	for _, r := range []*bufio.Reader{log, index} {
		b := make([]byte, len(format))
		if _, err := io.ReadFull(r, b); err != nil || string(b) != format {
			return corrupt
		}
	}
	j.offset = int64(len(format))
	for {
		var size uint32
		err := binary.Read(log, binary.BigEndian, &size)
		if err == io.EOF {
			if _, err = index.ReadByte(); err != io.EOF {
				return corrupt
			}
			break
		}
		if err != nil || size == 0 || size > 131072 {
			return corrupt
		}
		body := make([]byte, size)
		if _, err = io.ReadFull(log, body); err != nil {
			return corrupt
		}
		j.offset += int64(size) + 16
		expected := watermark(j.offset, body)
		var got [12]byte
		if _, err = io.ReadFull(log, got[:]); err != nil || got != expected {
			return corrupt
		}
		var s snapshot
		if json.Unmarshal(body, &s) != nil {
			return corrupt
		}
		id, e := s.Encounter, s.Fight
		old := j.world.fights[id]
		if e.Revision != old.Revision+1 || old.Revision != 0 && (old.Boss != e.Boss || old.Mode > curtain && old.Mode != e.Mode) {
			return corrupt
		}
		if prev, seen := j.world.byBoss[e.Boss]; seen && prev != id {
			return corrupt
		}
		if _, err = io.ReadFull(index, got[:]); err == io.EOF {
			// Crash after syncing a complete decision but before publishing its index.
			// Keep the decision (including any reservation); never replay issuance.
			if _, err = log.Peek(1); err != io.EOF {
				return corrupt
			}
			if _, err = j.mark.Write(expected[:]); err != nil {
				return err
			}
			if err = j.mark.Sync(); err != nil {
				return err
			}
		} else if err != nil || got != expected {
			return corrupt
		}
		e.Checkpoint = e.Tick
		j.world.index(id, e)
	}
	for id, e := range j.world.fights {
		for slot, d := range e.Claims {
			if d.Result == reserved {
				fmt.Fprintf(os.Stderr, "EndSustain pending review encounter=%016x%016x slot=%d claim=%016x%016x\n", id[0], id[1], slot, d.Token[0], d.Token[1])
			}
		}
	}
	return nil
}
func (j *journal) append(id key, e encounter) error {
	body, err := json.Marshal(snapshot{id, e})
	if err != nil {
		return err
	}
	if len(body) > 131072 {
		return corrupt
	}
	var frame bytes.Buffer
	binary.Write(&frame, binary.BigEndian, uint32(len(body)))
	frame.Write(body)
	j.offset += int64(len(body)) + 16
	mark := watermark(j.offset, body)
	frame.Write(mark[:])
	if _, err = j.log.Write(frame.Bytes()); err != nil {
		return err
	}
	if err = j.log.Sync(); err != nil {
		return err
	}
	if _, err = j.mark.Write(mark[:]); err != nil {
		return err
	}
	return j.mark.Sync()
}
