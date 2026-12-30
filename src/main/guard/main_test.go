package main

import (
	"bytes"
	"encoding/binary"
	"io"
	"math"
	"sync/atomic"
	"testing"
)

var testSerial atomic.Uint64

func testID() key { return key{1, testSerial.Add(1)} }

func fightRequest(hp float32) request {
	return request{ID: testID(), Boss: testID(), Instance: testID(), Token: testID(), Op: open, Tick: 700,
		Seed: state{HP: hp, Max: 100}, View: observation{ShownHP: hp, ShownMax: 100}}
}

// A new business operation is independent of the pipe sequence number.
func operation(q request, op byte) request {
	q.Op, q.Token = op, testID()
	return q
}

func submit(t *testing.T, w *world, q request, want byte) reply {
	t.Helper()
	r, err := w.apply(q)
	if err != nil || r.Result != want || r.Sequence != q.Sequence {
		t.Fatalf("op=%d tick=%d token=%v slot=%d: want result %d, got %+v, err=%v", q.Op, q.Tick, q.Token, q.Slot, want, r, err)
	}
	return r
}

func strike(t *testing.T, w *world, q request, op byte, amount float32, want byte) reply {
	t.Helper()
	start := byte(check)
	if op == blade {
		start = checkBlade
	}
	q.Amount = amount
	for _, step := range []byte{start, afterHurt} {
		r := submit(t, w, operation(q, step), allowed)
		if r.State.HP != q.View.ShownHP || r.State.Mode != active {
			t.Fatalf("op=%d changed health before commit: %+v", step, r)
		}
	}
	return submit(t, w, operation(q, op), want)
}

func deathRequestFor(q request) request {
	q = operation(q, finish)
	q.Slot, q.Count = deathSlot, 1
	copy(q.Description[:], "death")
	return q
}

func publishCurtain(q *request) {
	q.View.ShownHP, q.View.Action, q.View.Frame = 1, 8, 80
	q.View.Flags |= permitFlag
}

func pulses(t *testing.T, w *world, q *request, from, to int32) {
	t.Helper()
	for i := from + 1; i <= to; i++ {
		q.Tick++
		r := submit(t, w, operation(*q, pulse), allowed)
		if r.Progress != i || r.State.Mode != curtain || r.State.HP != 1 {
			t.Fatalf("pulse %d: %+v", i, r)
		}
	}
}

func TestHealth(t *testing.T) {
	w := newWorld()
	q := fightRequest(120000)
	q.Seed.Max, q.View.ShownMax = 120000, 120000
	expect := func(op byte, amount float32, code byte, hp float32, mode byte) {
		t.Helper()
		q.Amount = amount
		r := submit(t, w, operation(q, op), code)
		if r.State.HP != hp || r.State.Mode != mode || r.State.Max != q.View.ShownMax || r.Stage != -1 {
			t.Fatalf("op=%d tick=%d: %+v", op, q.Tick, r)
		}
	}
	// 限伤：单次伤害不超过最大生命的 1%（120000 → 1200）照常结算。
	expect(open, 0, allowed, 120000, active)
	q.Seed.HP, q.Seed.Max = 1, 5
	expect(open, 0, allowed, 120000, active)
	expect(check, 480, allowed, 120000, active)
	expect(afterHurt, 480, allowed, 120000, active)
	expect(hit, 480, allowed, 119520, active)
	q.View.ShownHP = 119520
	for i := 0; i < 30; i++ {
		q.Tick = 700 + int64(i)
		expect(check, 100, blocked, 119520, active)
		expect(checkBlade, 200000, blocked, 119520, active)
		expect(observe, 0, allowed, 119520, active)
	}
	q.Tick = 730
	expect(check, 108000, allowed, 119520, active)
	expect(afterHurt, math.Nextafter32(108000, 120000), blocked, 119520, cheated)
	expect(checkBlade, 100, blocked, 119520, cheated)
	expect(dismiss, 0, blocked, 119520, cheated)
	expect(finish, 0, blocked, 119520, cheated)

	reset := func(hp float32) {
		t.Helper()
		q = fightRequest(hp)
		expect(open, 0, allowed, hp, active)
	}
	limit := float32(100) * perHitLimit
	// 超过 1% 上限的单次伤害由账本回写原血量覆盖，不提示也不触发反作弊。
	reset(100)
	over := math.Nextafter32(limit, float32(math.Inf(1)))
	expect(check, over, allowed, 100, active)
	expect(afterHurt, over, allowed, 100, active)
	expect(hit, over, blocked, 100, active)
	reset(100)
	expect(check, limit, allowed, 100, active)
	expect(afterHurt, limit, allowed, 100, active)
	expect(hit, limit, allowed, 100-limit, active)
	q.View.ShownHP = 100 - limit
	reset(100)
	expect(check, 0.25, allowed, 100, active)
	expect(afterHurt, 0.25, allowed, 100, active)
	expect(hit, 0.25, allowed, 99.75, active)
	// 90% 反作弊线仍只在 >90% 时触发，与 1% 限伤互不影响。
	reset(100)
	expect(check, 90, allowed, 100, active)
	expect(afterHurt, 90, allowed, 100, active)
	expect(hit, 90, blocked, 100, active)
	// 授权之刃越过 90% 与 1% 两条上限。
	reset(100)
	expect(checkBlade, 91, allowed, 100, active)
	expect(afterHurt, 91, allowed, 100, active)
	expect(blade, 91, allowed, 9, active)
	q.View.ShownHP = 9
	// 合法击杀进入幕间。
	reset(0.25)
	expect(check, 0.25, allowed, 0.25, active)
	expect(afterHurt, 0.25, allowed, 0.25, active)
	expect(hit, 0.25, allowed, 1, curtain)
	expect(finish, 0, blocked, 1, cheated)
	// 无预检、错序的 hit 调用只是忽略；未授权死亡类仍反作弊。
	for _, op := range []byte{hit, blade, afterHurt} {
		reset(100)
		expect(op, 0.25, blocked, 100, active)
	}
	for _, op := range []byte{finish, unauthorized, deathRequest} {
		reset(100)
		expect(op, 0.25, blocked, 100, cheated)
	}
	for _, v := range []float32{0, -1, float32(math.NaN()), float32(math.Inf(1))} {
		reset(100)
		expect(check, v, blocked, 100, active)
	}
	for _, v := range []float32{91, math.Nextafter32(90, 91)} {
		reset(100)
		expect(check, v, blocked, 100, cheated)
	}
	reset(100)
	expect(check, 5, allowed, 100, active)
	q.Tick++
	expect(afterHurt, 5, blocked, 100, active)
	reset(100)
	expect(check, 5, allowed, 100, active)
	expect(afterHurt, 5, allowed, 100, active)
	expect(blade, 91, blocked, 100, cheated)
	reset(100)
	expect(checkBlade, 5, allowed, 100, active)
	expect(afterHurt, 5, allowed, 100, active)
	expect(hit, 5, blocked, 100, active)
	reset(100)
	expect(check, 5, allowed, 100, active)
	expect(afterHurt, 5, allowed, 100, active)
	expect(afterHurt, 5, blocked, 100, active)
}

// 授权超限（喵切）：豁免 90% 反作弊检查，但仍受限伤 1% 与阶段锁血。
func TestHeavyAuthorization(t *testing.T) {
	w, q := newWorld(), fightRequest(100)
	submit(t, w, q, allowed)
	q.Amount = 91
	submit(t, w, operation(q, checkHeavy), allowed)
	submit(t, w, operation(q, afterHurt), allowed)
	r := submit(t, w, operation(q, hit), blocked)
	if r.State.HP != 100 || r.State.Mode != active {
		t.Fatalf("heavy over-limit hit must be capped, not cheat: %+v", r)
	}
	q.Amount = 0.25
	submit(t, w, operation(q, checkHeavy), allowed)
	submit(t, w, operation(q, afterHurt), allowed)
	if r = submit(t, w, operation(q, hit), allowed); r.State.HP != 99.75 || r.State.Mode != active {
		t.Fatalf("heavy hit within cap: %+v", r)
	}
	q = fightRequest(100)
	submit(t, w, q, allowed)
	q.Amount = 91
	submit(t, w, operation(q, checkHeavy), allowed)
	if r = submit(t, w, operation(q, blade), blocked); r.State.HP != 100 || r.State.Mode != active {
		t.Fatalf("heavy pending must reject blade op: %+v", r)
	}
	// 阶段锁血门槛对授权超限同样生效。
	w2, q2 := newWorld(), fightRequest(66)
	q2.View.Flags = ritualFlag | endFlag
	submit(t, w2, q2, allowed)
	q2.Amount = 0.25
	submit(t, w2, operation(q2, checkHeavy), allowed)
	submit(t, w2, operation(q2, afterHurt), allowed)
	if r = submit(t, w2, operation(q2, hit), blocked); r.State.HP != 66 || r.Stage != 0 {
		t.Fatalf("heavy hit must not cross stage gate: %+v", r)
	}
}

func TestProjection(t *testing.T) {
	w, q := newWorld(), fightRequest(100)
	submit(t, w, q, allowed)
	q.View = observation{ShownHP: 100, ShownMax: 100, X: -100, Y: 42, Z: 30, Dimension: 5, Phase: 3, Social: -1, Action: 8, Frame: 900}
	r := submit(t, w, operation(q, observe), allowed)
	if r.State != q.Seed || r.Stage != -1 || r.Progress != 0 || w.fights[q.ID].View != q.View {
		t.Fatalf("ordinary observations must not adjudicate combat: %+v", r)
	}
	// 改血幅度不超过最大生命 50%：只回写账本血量，不提示也不反作弊。
	for _, shown := range []float32{50, 99, 100, 150} {
		w, q := newWorld(), fightRequest(100)
		submit(t, w, q, allowed)
		q.View = observation{ShownHP: shown, ShownMax: 100}
		r := submit(t, w, operation(q, observe), allowed)
		if r.State != q.Seed || r.State.Mode != active {
			t.Fatalf("health edit within 50%% must only write back: %v: %+v", shown, r)
		}
	}
	// 改血幅度超过最大生命 50% 按作弊处理。
	for _, shown := range []float32{math.Nextafter32(50, 0), 49, 151, math.Nextafter32(150, 200), 0, float32(math.Inf(1)), float32(math.NaN())} {
		w, q := newWorld(), fightRequest(100)
		submit(t, w, q, allowed)
		q.View = observation{ShownHP: shown, ShownMax: 100}
		r := submit(t, w, operation(q, observe), blocked)
		if r.State.Mode != cheated || r.State.HP != 100 {
			t.Fatalf("health edit over 50%%: %v: %+v", shown, r)
		}
	}
	// 事件标志仍按反作弊处理。
	for _, flags := range []int32{16, 64, 128} {
		w, q := newWorld(), fightRequest(100)
		submit(t, w, q, allowed)
		q.View = observation{ShownHP: 100, ShownMax: 100, Flags: flags}
		r := submit(t, w, operation(q, observe), blocked)
		if r.State.Mode != cheated || r.State.HP != 100 {
			t.Fatalf("incident flags %d: %+v", flags, r)
		}
	}
}

func TestCurtain(t *testing.T) {
	w, q := newWorld(), fightRequest(90)
	submit(t, w, q, allowed)
	r := strike(t, w, q, blade, 1000, allowed)
	if r.State.HP != 1 || r.State.Mode != curtain || r.Progress != 0 {
		t.Fatalf("blade: %+v", r)
	}
	q.Amount = 42
	q.View.ShownHP = 1
	submit(t, w, operation(q, check), blocked)
	publishCurtain(&q)
	q.Tick += 10000
	submit(t, w, operation(q, observe), allowed)
	submit(t, w, deathRequestFor(q), blocked)
	for _, bad := range []observation{{Action: 8, Frame: 80, ShownHP: 1}, {Action: 8, Flags: permitFlag, ShownHP: 2}, {Action: 7, Flags: permitFlag, ShownHP: 1}} {
		q.Tick++
		invalid := operation(q, pulse)
		invalid.View = bad
		if r = submit(t, w, invalid, allowed); r.Progress != 0 || r.State.Mode != curtain {
			t.Fatalf("invalid pulse advanced curtain: %+v", r)
		}
	}
	pulses(t, w, &q, 0, 79)
	if r = submit(t, w, operation(q, pulse), allowed); r.Progress != 79 {
		t.Fatalf("duplicate tick advanced curtain: %+v", r)
	}
	submit(t, w, deathRequestFor(q), blocked)
	q.View.Frame = 79
	pulses(t, w, &q, 79, 80)
	submit(t, w, deathRequestFor(q), blocked)
	q.View.Frame = 80
	q.Tick++
	if r = submit(t, w, operation(q, pulse), allowed); r.Progress != 80 {
		t.Fatalf("uncapped progress: %+v", r)
	}
	submit(t, w, operation(q, finish), review) // no death entitlement
	death := deathRequestFor(q)
	r = submit(t, w, death, allowed)
	if r.State.HP != 0 || r.State.Mode != dead || r.Last != death.Token {
		t.Fatalf("death: %+v", r)
	}
	submit(t, w, death, replay)
	submit(t, w, deathRequestFor(q), blocked)
	r = submit(t, w, operation(q, release), allowed)
	if r.State.Mode != dead || r.State.HP != 0 || w.fights[q.ID].Instance != (key{}) || len(w.fights) != 1 {
		t.Fatalf("release must only unbind: %+v", r)
	}
}

func TestInvalidFinishProjection(t *testing.T) {
	for _, fault := range []observation{{Action: 8, Frame: 80, ShownHP: 1}, {Action: 8, Frame: 80, Flags: permitFlag, ShownHP: 2}, {Action: 7, Frame: 80, Flags: permitFlag, ShownHP: 1}} {
		w, q := newWorld(), fightRequest(90)
		submit(t, w, q, allowed)
		strike(t, w, q, blade, 1000, allowed)
		publishCurtain(&q)
		pulses(t, w, &q, 0, 80)
		q.View = fault
		r := submit(t, w, deathRequestFor(q), blocked)
		if r.State.Mode != cheated || r.State.HP != 1 || len(w.fights[q.ID].Claims) != 0 {
			t.Fatalf("invalid finish %+v: %+v", fault, r)
		}
	}
}

func TestProtocol(t *testing.T) {
	if binary.Size(request{}) != 710 || binary.Size(reply{}) != 58 || requestFrame != 0x45530201 || replyFrame != 0x45530202 {
		t.Fatal("v2 protocol changed")
	}
	var in, out bytes.Buffer
	q := fightRequest(50)
	q.Amount = 0.25
	for i, op := range []byte{open, check, afterHurt, hit} {
		q.Sequence, q.Op, q.Token = uint64(i+1), op, testID()
		// Encode the JVM field order independently of the Go request struct.
		for _, field := range []any{q.Sequence, q.ID, q.Tick, q.Op, q.Amount, q.Seed, q.View,
			q.Boss, q.Instance, q.Previous, q.Token, q.Recipient, q.Slot, q.Count, q.Description} {
			if err := binary.Write(&in, binary.BigEndian, field); err != nil {
				t.Fatal(err)
			}
		}
	}
	if err := run(&in, &out); err != io.EOF || out.Len() != 4*58 {
		t.Fatalf("err=%v, reply bytes=%d", err, out.Len())
	}
	for i := uint64(1); i <= 4; i++ {
		want := reply{Sequence: i, Result: allowed, State: q.Seed, Stage: -1, Revision: 1}
		if i == 4 {
			want.State.HP, want.State.Until, want.Revision, want.Last = 49.75, 730, 2, q.Token
		}
		var got reply
		for _, field := range []any{&got.Sequence, &got.Result, &got.State, &got.Revision, &got.Progress, &got.Stage, &got.Last} {
			if err := binary.Read(&out, binary.BigEndian, field); err != nil {
				t.Fatal(err)
			}
		}
		if got != want {
			t.Fatalf("got %+v, want %+v", got, want)
		}
	}
	q.Sequence = 2
	if err := binary.Write(&in, binary.BigEndian, q); err != nil {
		t.Fatal(err)
	}
	for _, size := range []int{709, 710} {
		if err := run(bytes.NewReader(in.Bytes()[:size]), &out); err != io.ErrUnexpectedEOF || out.Len() != 0 {
			t.Fatalf("accepted truncated or out-of-order frame: bytes=%d err=%v", size, err)
		}
	}
}
