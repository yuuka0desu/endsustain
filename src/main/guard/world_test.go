package main

import (
	"bytes"
	"encoding/binary"
	"io"
	"math"
	"os"
	"path/filepath"
	"testing"
)

func testJournal(t *testing.T, root string) *journal {
	t.Helper()
	j, err := openJournal(root)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(j.close)
	return j
}

func restart(t *testing.T, j *journal) *journal {
	t.Helper()
	root := filepath.Dir(j.mark.Name())
	j.close()
	return testJournal(t, root)
}

func wireRequest(t *testing.T, j *journal, q request, out io.Writer) error {
	t.Helper()
	var in bytes.Buffer
	q.Sequence = 1
	if err := binary.Write(&in, binary.BigEndian, q); err != nil {
		t.Fatal(err)
	}
	return run(&in, out, j)
}

type brokenPipe struct{}

func (brokenPipe) Write([]byte) (int, error) { return 0, io.ErrClosedPipe }

func loseReply(t *testing.T, j *journal, q request) {
	t.Helper()
	if err := wireRequest(t, j, q, brokenPipe{}); err != io.ErrClosedPipe {
		t.Fatalf("op=%d: expected broken reply pipe, got %v", q.Op, err)
	}
}

func TestLegacyOpen(t *testing.T) {
	w := newWorld()
	for _, invalid := range []func(*request){
		func(q *request) { q.Seed.HP = 0 },
		func(q *request) { q.Seed.HP = 101 },
		func(q *request) { q.Seed.HP = float32(math.NaN()) },
		func(q *request) { q.Seed.Max = float32(math.Inf(1)) },
		func(q *request) { q.Seed.Until = -1 },
		func(q *request) { q.Seed.Until = q.Tick + 31 },
		func(q *request) { q.Seed.Mode = dead },
		func(q *request) { q.View.Flags = grantedFlag },
		func(q *request) { q.View.Flags = knownFlag },
		func(q *request) { q.View.Flags = ritualFlag },
		func(q *request) { q.View.Flags = ritualFlag | netherFlag },
		func(q *request) { q.Seed.Mode = curtain; publishCurtain(q) },
		func(q *request) { q.Seed.Mode, q.Seed.HP = curtain, 1; publishCurtain(q); q.View.Flags = 0 },
		func(q *request) { q.Seed.Mode, q.Seed.HP = curtain, 1; publishCurtain(q); q.View.Action = 7 },
	} {
		q := fightRequest(90)
		invalid(&q)
		submit(t, w, q, review)
		submit(t, w, operation(q, observe), missing)
	}
	if len(w.fights) != 0 || len(w.byBoss) != 0 {
		t.Fatal("an unconfirmed migration created an encounter")
	}
	for stage, flag := range []int32{endFlag, netherFlag, overworldFlag} {
		q := fightRequest([]float32{70, 34, 20}[stage])
		q.View.Flags, q.View.Phase = ritualFlag|flag, int32(stage)
		q.Seed.Until = q.Tick + 30
		r := submit(t, w, q, allowed)
		if r.Stage != int32(stage) || r.State != q.Seed || r.Revision != 1 {
			t.Fatalf("migration: %+v", r)
		}
		q.View.Flags |= grantedFlag
		submit(t, w, operation(q, open), review)
	}
	for _, flag := range []int32{64, 128} {
		q := fightRequest(1)
		q.Seed.Mode = curtain
		publishCurtain(&q)
		q.View.Flags |= flag
		r := submit(t, w, q, blocked)
		if r.State.Mode != cheated || r.State.HP != 1 {
			t.Fatalf("flag=%d: %+v", flag, r)
		}
		submit(t, w, deathRequestFor(q), blocked)
	}
}

func TestJournalNonFiniteProjection(t *testing.T) {
	for _, hp := range []float64{math.NaN(), math.Inf(1), math.Inf(-1)} {
		j, q := testJournal(t, t.TempDir()), fightRequest(100)
		q.View.X, q.View.Y, q.View.Z = math.NaN(), math.Inf(1), math.Inf(-1)
		q.View.ShownMax = float32(math.Inf(1))
		if r := submit(t, j.world, q, allowed); r.State != q.Seed {
			t.Fatalf("observation alone changed combat: %+v", r)
		}
		q.View.ShownHP = float32(hp)
		r := submit(t, j.world, operation(q, observe), blocked)
		if r.State.Mode != cheated || r.State.HP != 100 {
			t.Fatalf("non-finite projected HP: %+v", r)
		}
		j = restart(t, j)
		e := j.world.fights[q.ID]
		if e.state != r.State || e.View != (observation{Flags: 0x1f << 20}) {
			t.Fatalf("lost decision or non-finite audit flags: %+v", e)
		}
	}
}

func TestCurtainRecovery(t *testing.T) {
	j, q := testJournal(t, t.TempDir()), fightRequest(1)
	q.Seed.Mode = curtain
	publishCurtain(&q)
	r := submit(t, j.world, q, allowed)
	if r.Progress != 0 || r.Stage != -1 || r.State != q.Seed {
		t.Fatalf("uploaded frame granted progress: %+v", r)
	}
	submit(t, j.world, deathRequestFor(q), blocked)
	pulses(t, j.world, &q, 0, 29)
	j = restart(t, j) // Only complete ten-pulse checkpoints survive a crash.
	q.Instance, q.Tick = testID(), 5
	q.Seed = state{HP: 100, Max: 100}
	q.View.ShownHP = 100
	r = submit(t, j.world, operation(q, open), allowed)
	if r.Progress != 20 || r.State.Mode != curtain || r.State.HP != 1 {
		t.Fatalf("restored unconfirmed progress or stale seed: %+v", r)
	}
	publishCurtain(&q)
	if r = submit(t, j.world, operation(q, pulse), allowed); r.Progress != 20 {
		t.Fatalf("reconnect tick counted twice: %+v", r)
	}
	pulses(t, j.world, &q, 20, 79)
	submit(t, j.world, deathRequestFor(q), blocked)
	pulses(t, j.world, &q, 79, 80)
	if r = submit(t, j.world, deathRequestFor(q), allowed); r.State.Mode != dead || r.State.HP != 0 {
		t.Fatalf("restored curtain did not finish: %+v", r)
	}
}

func TestHitRecoveryAndImmunity(t *testing.T) {
	j, q := testJournal(t, t.TempDir()), fightRequest(100)
	submit(t, j.world, q, allowed)
	q.Amount = 0.25
	submit(t, j.world, operation(q, check), allowed)
	submit(t, j.world, operation(q, afterHurt), allowed)
	lost := operation(q, hit)
	loseReply(t, j, lost)
	j = restart(t, j)
	q.Instance, q.View.ShownHP = testID(), 1
	q.View.Flags = knownFlag
	r := submit(t, j.world, operation(q, open), allowed)
	if r.Last != lost.Token || r.State != (state{HP: 99.75, Max: 100, Until: 730}) || r.Revision != 2 {
		t.Fatalf("lost hit result: %+v", r)
	}
	lost.Instance = q.Instance
	retry := submit(t, j.world, lost, replay)
	if retry.State != r.State || retry.Revision != r.Revision || retry.Last != r.Last {
		t.Fatalf("hit replay changed state: %+v", retry)
	}
	q.View.ShownHP, q.Tick = 99.75, 707
	submit(t, j.world, operation(q, observe), allowed)
	submit(t, j.world, operation(q, release), allowed)
	j = restart(t, j)
	q.Tick, q.Instance = 10, testID()
	r = submit(t, j.world, operation(q, open), allowed)
	if r.State.Until != 33 || r.State.HP != 99.75 || r.Last != lost.Token {
		t.Fatalf("clock rollback lost remaining immunity: %+v", r)
	}
	for ; q.Tick < 33; q.Tick++ {
		submit(t, j.world, operation(q, check), blocked)
		submit(t, j.world, operation(q, checkBlade), blocked)
	}
	r = strike(t, j.world, q, hit, 0.25, allowed)
	if r.State.HP != 99.5 || r.State.Until != 63 || r.Last == lost.Token {
		t.Fatalf("first legal hit after rollback: %+v", r)
	}
	j = restart(t, j)
	q.Instance = testID()
	submit(t, j.world, operation(q, open), allowed)
	lost.Instance, lost.Tick = q.Instance, q.Tick
	if retry = submit(t, j.world, lost, replay); retry.State != r.State || retry.Last != r.Last || retry.Revision != r.Revision {
		t.Fatalf("older operation was not remembered: %+v", retry)
	}
}

func TestHitChainDoesNotCrossInstances(t *testing.T) {
	for _, order := range []string{"releaseFirst", "bindFirst", "restart"} {
		t.Run(order, func(t *testing.T) {
			j, q := testJournal(t, t.TempDir()), fightRequest(100)
			submit(t, j.world, q, allowed)
			q.Amount = 5
			submit(t, j.world, operation(q, check), allowed)
			submit(t, j.world, operation(q, afterHurt), allowed)
			switch order {
			case "releaseFirst":
				submit(t, j.world, operation(q, release), allowed)
			case "bindFirst":
				q.Previous = q.Instance
			case "restart":
				j = restart(t, j)
			}
			q.Instance = testID()
			submit(t, j.world, operation(q, open), allowed)
			r := submit(t, j.world, operation(q, hit), blocked)
			if r.State.HP != 100 || r.State.Mode != active {
				t.Fatalf("cross-instance hit: %+v", r)
			}
		})
	}
}

func TestPhaseHandoff(t *testing.T) {
	for _, order := range []string{"bindFirst", "releaseFirst"} {
		t.Run(order, func(t *testing.T) {
			w, q := newWorld(), fightRequest(70)
			q.View.Flags = ritualFlag | endFlag
			submit(t, w, q, allowed)
			q.Amount = 10
			q.View.Flags |= transitionFlag
			submit(t, w, operation(q, check), blocked)
			submit(t, w, operation(q, checkBlade), blocked)
			q.View.Flags &^= transitionFlag
			for stage, gate := range []float32{66, 33} {
				next := operation(q, open)
				next.Instance, next.Previous = testID(), q.Instance
				next.View.Phase, next.View.Flags = int32(stage+1), ritualFlag|[]int32{netherFlag, overworldFlag}[stage]
				submit(t, w, next, review) // too early
				for q.View.ShownHP > gate {
					want := max(gate, q.View.ShownHP-0.25)
					r := strike(t, w, q, hit, 0.25, allowed)
					if r.State.HP != want || r.Stage != int32(stage) || r.State.Mode != active {
						t.Fatalf("gate %.0f: %+v", gate, r)
					}
					q.Tick, q.View.ShownHP = q.Tick+30, want
				}
				if r := strike(t, w, q, hit, 0.25, blocked); r.State.HP != gate || r.Stage != int32(stage) {
					t.Fatalf("damage past gate: %+v", r)
				}
				wrong := operation(next, open)
				wrong.Tick, wrong.View.Flags = q.Tick, ritualFlag|[]int32{overworldFlag, endFlag}[stage]
				submit(t, w, wrong, review) // no skipping or reversing
				next.Tick, next.Previous = q.Tick, key{}
				submit(t, w, operation(next, open), review) // cannot displace a live instance
				if order == "releaseFirst" {
					submit(t, w, operation(q, release), allowed)
				} else {
					next.Previous = q.Instance
				}
				r := submit(t, w, operation(next, open), allowed)
				if r.State.HP != gate || r.Stage != int32(stage+1) || r.State.Mode != active {
					t.Fatalf("handoff: %+v", r)
				}
				submit(t, w, operation(q, release), blocked)
				submit(t, w, operation(q, observe), review)
				q = next
				q.View.ShownHP = gate
				submit(t, w, operation(q, observe), allowed)
			}
			if r := strike(t, w, q, hit, 0.25, allowed); r.Stage != 2 || r.State.HP != 32.75 {
				t.Fatalf("damage after handoff: %+v", r)
			}
		})
	}
	w, q := newWorld(), fightRequest(70)
	q.View.Flags = endFlag
	submit(t, w, q, allowed)
	if r := strike(t, w, q, hit, 0.25, allowed); r.State.HP != 69.75 || r.Stage != -1 {
		t.Fatalf("non-ritual fight clamped: %+v", r)
	}
}

func materials(q request) request {
	q = operation(q, receipt)
	q.Recipient, q.Count = testID(), 9
	copy(q.Description[:], "a,b,c,d,e,f,g,h,i")
	return q
}

func refundUnit(m request, slot int32) request {
	m = operation(m, claim)
	m.Slot = slot
	return m
}

func reward(q request) request {
	q = operation(q, claim)
	q.Recipient, q.Slot, q.Count = testID(), rewardSlot, 2
	copy(q.Description[:], "loot,experience")
	return q
}

// Queries, acknowledgements and retries refer to the original claim, not a new operation.
func sameClaim(q request, op byte) request {
	q.Op = op
	return q
}

func TestTerminalRollback(t *testing.T) {
	for name, mode := range map[string]byte{"death": dead, "incident": cheated, "detonator": dismissed} {
		t.Run(name, func(t *testing.T) {
			j, q := testJournal(t, t.TempDir()), fightRequest(70)
			q.View.Flags = ritualFlag | endFlag
			stale := q
			submit(t, j.world, q, allowed)
			m := materials(q)
			submit(t, j.world, m, allowed)
			var terminal reply
			switch mode {
			case dead:
				strike(t, j.world, q, blade, 1000, allowed)
				publishCurtain(&q)
				pulses(t, j.world, &q, 0, 80)
				terminal = submit(t, j.world, deathRequestFor(q), allowed)
			case cheated:
				terminal = submit(t, j.world, operation(q, unauthorized), blocked)
			case dismissed:
				for q.View.ShownHP > 66 {
					want := q.View.ShownHP - 0.25
					r := strike(t, j.world, q, hit, 0.25, allowed)
					if r.State.HP != want {
						t.Fatalf("expected end threshold: %+v", r)
					}
					q.Tick, q.View.ShownHP = q.Tick+30, want
				}
				terminal = submit(t, j.world, operation(q, dismiss), allowed)
			}
			if terminal.State.Mode != mode || terminal.Last == (key{}) {
				t.Fatalf("wrong terminal: %+v", terminal)
			}
			for _, op := range []byte{finish, dismiss, unauthorized, deathRequest} {
				if r := submit(t, j.world, operation(q, op), blocked); r.State != terminal.State || r.Revision != terminal.Revision {
					t.Fatalf("terminal changed: %+v", r)
				}
			}
			submit(t, j.world, operation(q, release), allowed)
			for i := 0; i < 2; i++ {
				j = restart(t, j)
				stale.Instance, stale.Tick = testID(), 1
				r := submit(t, j.world, operation(stale, open), blocked)
				if r.State != terminal.State || r.Revision != terminal.Revision || r.Last != terminal.Last || j.world.fights[q.ID].Instance != (key{}) {
					t.Fatalf("stale entity reopened terminal: %+v", r)
				}
				other := operation(stale, open)
				other.ID = testID()
				submit(t, j.world, other, review)
				other = operation(stale, open)
				other.Boss = testID()
				submit(t, j.world, other, review)
				stale.View.Flags |= grantedFlag | knownFlag
				submit(t, j.world, reward(stale), review)
				if mode != cheated {
					submit(t, j.world, refundUnit(m, 0), review)
				}
			}
		})
	}
}

func TestDeathAuthorization(t *testing.T) {
	for _, boundary := range []string{"lostGrant", "callbackClosed"} {
		t.Run(boundary, func(t *testing.T) {
			j, q := testJournal(t, t.TempDir()), fightRequest(1)
			q.Seed.Mode = curtain
			publishCurtain(&q)
			submit(t, j.world, q, allowed)
			pulses(t, j.world, &q, 0, 80)
			death := deathRequestFor(q)
			submit(t, j.world, operation(death, claim), review) // only FINISH may grant this slot
			want := byte(reserved)
			if boundary == "lostGrant" {
				loseReply(t, j, death)
			} else {
				submit(t, j.world, death, allowed)
				submit(t, j.world, sameClaim(death, ack), allowed)
				submit(t, j.world, reward(q), review) // no late first reward after callback
				want = executed
			}
			j = restart(t, j)
			r := submit(t, j.world, sameClaim(death, query), want)
			if r.Last != death.Token || r.State.Mode != dead || r.State.HP != 0 {
				t.Fatalf("lost death decision: %+v", r)
			}
			submit(t, j.world, operation(death, query), review)
			submit(t, j.world, operation(q, open), blocked)
			submit(t, j.world, reward(q), review)
		})
	}
}

func TestReceiptEligibility(t *testing.T) {
	w, q := newWorld(), fightRequest(100)
	submit(t, w, q, allowed)
	submit(t, w, operation(q, unauthorized), blocked)
	m := materials(q)
	submit(t, w, m, review)
	submit(t, w, refundUnit(m, 0), review)
	q = fightRequest(100)
	q.View.Flags = ritualFlag | endFlag
	submit(t, w, q, allowed)
	m = materials(q)
	for _, change := range []func(*request){
		func(q *request) { q.Recipient = key{} },
		func(q *request) { q.Count = 0 },
		func(q *request) { q.Count = 65 },
		func(q *request) { q.Description = [512]byte{} },
		func(q *request) { q.Description[0] = 0xff },
	} {
		bad := operation(m, receipt)
		change(&bad)
		submit(t, w, bad, review)
	}
	submit(t, w, m, allowed)
	submit(t, w, refundUnit(m, 0), review)
	submit(t, w, reward(q), review)
	submit(t, w, operation(q, unauthorized), blocked)
	submit(t, w, refundUnit(m, -3), review)
	submit(t, w, refundUnit(m, 9), review)
	for _, change := range []func(*request){
		func(q *request) { q.Recipient = testID() },
		func(q *request) { q.Count-- },
		func(q *request) { q.Description[0]++ },
	} {
		bad := operation(m, receipt)
		change(&bad)
		submit(t, w, bad, review)
		submit(t, w, refundUnit(bad, 0), review)
	}
	submit(t, w, refundUnit(m, 0), allowed)
}

func readyClaim(t *testing.T, w *world, slot int32) request {
	t.Helper()
	q := fightRequest(100)
	q.View.Flags = ritualFlag | endFlag
	submit(t, w, q, allowed)
	if slot == rewardSlot {
		strike(t, w, q, blade, 1000, allowed)
		publishCurtain(&q)
		pulses(t, w, &q, 0, 80)
		death := deathRequestFor(q)
		submit(t, w, death, allowed)
		submit(t, w, sameClaim(death, query), reserved)
		bad := reward(q)
		bad.Instance = testID()
		submit(t, w, bad, review)
		return reward(q)
	}
	m := materials(q)
	submit(t, w, m, allowed)
	submit(t, w, operation(q, unauthorized), blocked)
	return refundUnit(m, slot)
}

func assertClaim(t *testing.T, w *world, c request, status byte, revision uint64) {
	t.Helper()
	for _, q := range []request{sameClaim(c, query), c} {
		if r := submit(t, w, q, status); r.Revision != revision {
			t.Fatalf("replay wrote another decision: %+v", r)
		}
	}
	other := operation(c, claim)
	submit(t, w, other, review)
	submit(t, w, sameClaim(other, ack), review)
	other = sameClaim(c, query)
	other.Recipient = testID()
	submit(t, w, other, review)
	other = sameClaim(c, ack)
	other.Description[0]++
	submit(t, w, other, review)
	if status == executed {
		submit(t, w, sameClaim(c, ack), executed)
	}
	if r := submit(t, w, sameClaim(c, query), status); r.Revision != revision {
		t.Fatalf("claim changed by conflict or duplicate acknowledgement: %+v", r)
	}
}

func TestDeliveryRecovery(t *testing.T) {
	for kind, slot := range map[string]int32{"reward": rewardSlot, "refund": 0} {
		for _, boundary := range []string{"lostGrant", "beforeSave", "partial", "lostAck", "lateAck"} {
			t.Run(kind+"/"+boundary, func(t *testing.T) {
				j := testJournal(t, t.TempDir())
				c := readyClaim(t, j.world, slot)
				before := submit(t, j.world, sameClaim(c, query), missing)
				submit(t, j.world, sameClaim(c, ack), review)
				if boundary == "lostGrant" {
					loseReply(t, j, c)
				} else {
					submit(t, j.world, c, allowed)
				}
				status, revision := byte(reserved), before.Revision+1
				switch boundary {
				case "partial":
					partial := sameClaim(c, ack)
					partial.Count--
					submit(t, j.world, partial, review)
				case "lostAck":
					loseReply(t, j, sameClaim(c, ack))
					status, revision = executed, revision+1
				}
				for i := 0; i < 2; i++ {
					j = restart(t, j)
					assertClaim(t, j.world, c, status, revision)
					if i == 0 && boundary == "lateAck" {
						submit(t, j.world, sameClaim(c, ack), allowed)
						status, revision = executed, revision+1
					}
				}
			})
		}
	}
}

func TestPartialRefund(t *testing.T) {
	j := testJournal(t, t.TempDir())
	var units [9]request
	units[0] = readyClaim(t, j.world, 0)
	for i := 1; i < len(units); i++ {
		units[i] = refundUnit(units[0], int32(i))
	}
	submit(t, j.world, units[0], allowed)
	submit(t, j.world, sameClaim(units[0], ack), allowed)
	loseReply(t, j, units[1])
	j = restart(t, j)
	submit(t, j.world, operation(units[0], receipt), allowed) // stale receipt, same manifest
	collision := units[1]
	collision.Slot = 2
	submit(t, j.world, collision, review)
	for _, unit := range units[2:] {
		submit(t, j.world, sameClaim(unit, query), missing)
		submit(t, j.world, unit, allowed)
		submit(t, j.world, sameClaim(unit, ack), allowed)
	}
	j = restart(t, j)
	for i, unit := range units {
		status := byte(executed)
		if i == 1 {
			status = reserved
		}
		submit(t, j.world, sameClaim(unit, query), status)
		submit(t, j.world, unit, status)
		submit(t, j.world, operation(unit, claim), review)
	}
}

func TestJournalDamage(t *testing.T) {
	for _, damage := range []string{"logTail", "indexTail", "wholeEvent", "twoMarks", "logBody", "indexBody", "logVersion", "indexVersion", "logDeleted", "indexDeleted", "directoryDeleted"} {
		t.Run(damage, func(t *testing.T) {
			root := t.TempDir()
			j := testJournal(t, root)
			q := fightRequest(100)
			submit(t, j.world, q, allowed)
			first := j.offset
			submit(t, j.world, operation(q, dismiss), allowed)
			log, index := j.log.Name(), j.mark.Name()
			j.close()
			var err error
			switch damage {
			case "logTail":
				err = os.Truncate(log, j.offset-1)
			case "indexTail":
				err = os.Truncate(index, int64(len(format))+23)
			case "wholeEvent":
				err = os.Truncate(log, first)
			case "twoMarks":
				err = os.Truncate(index, int64(len(format)))
			case "logDeleted":
				err = os.Remove(log)
			case "indexDeleted":
				err = os.Remove(index)
			case "directoryDeleted":
				err = os.RemoveAll(filepath.Dir(log))
			default:
				path, pos := log, int64(len(format))+5
				if damage == "indexBody" || damage == "indexVersion" {
					path = index
				}
				if damage == "logVersion" || damage == "indexVersion" {
					pos = int64(len(format)) - 2
				}
				data, readErr := os.ReadFile(path)
				if readErr != nil {
					t.Fatal(readErr)
				}
				data[pos] ^= 1
				err = os.WriteFile(path, data, 0600)
			}
			if err != nil {
				t.Fatal(err)
			}
			for i := 0; i < 2; i++ {
				if recovered, err := openJournal(root); err == nil {
					recovered.close()
					t.Fatal("silently rebuilt a damaged ledger")
				}
			}
		})
	}
}

func TestJournalWriteFailure(t *testing.T) {
	for _, file := range []string{"log", "index"} {
		for name, op := range map[string]byte{"grant": claim, "ack": ack} {
			t.Run(file+"/"+name, func(t *testing.T) {
				j := testJournal(t, t.TempDir())
				c := readyClaim(t, j.world, 0)
				before, after := byte(missing), byte(reserved)
				if op == ack {
					submit(t, j.world, c, allowed)
					before, after = reserved, executed
				}
				queryClaim := sameClaim(c, query)
				confirmed := submit(t, j.world, queryClaim, before)
				broken := j.log
				if file == "index" {
					broken = j.mark
				}
				if err := broken.Close(); err != nil {
					t.Fatal(err)
				}
				var out bytes.Buffer
				err := wireRequest(t, j, sameClaim(c, op), &out)
				if err == nil || err == io.EOF || out.Len() != 0 {
					t.Fatalf("uncertain write answered: err=%v, bytes=%d", err, out.Len())
				}
				if r := submit(t, j.world, queryClaim, before); r != confirmed {
					t.Fatalf("failed write published in-memory decision: %+v", r)
				}
				// An unpublished but fully synced log entry must survive the index crash.
				want, revision := before, confirmed.Revision
				if file == "index" {
					want, revision = after, revision+1
				}
				for i := 0; i < 2; i++ {
					j = restart(t, j)
					if r := submit(t, j.world, queryClaim, want); r.Revision != revision {
						t.Fatalf("wrong recovered decision: %+v", r)
					}
					if want != missing {
						submit(t, j.world, c, want)
					}
				}
			})
		}
	}
}
