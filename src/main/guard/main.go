// One authenticated pipe and one world journal per logical Minecraft server. No listener.
package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"math"
	"os"
)

const (
	open byte = iota
	observe
	check
	hit
	blade
	finish
	dismiss
	release
	checkBlade
	afterHurt
	unauthorized
	deathRequest
	checkHeavy
	pulse
	receipt
	claim
	ack
	query
)
const (
	active byte = iota
	curtain
	cheated
	dead
	dismissed
)
const (
	blocked byte = iota
	allowed
	rejected
	review
	reserved
	executed
	missing
	replay
)
const (
	spellOrWeapon byte = iota + 1
	authorizedBlade
	// 授权超限：豁免 90% 单次伤害反作弊检查，但仍受限伤（1%）与阶段锁血。
	authorizedHeavy
)
const (
	endFlag        = 1
	netherFlag     = 2
	transitionFlag = 4
	incidentFlags  = 16 | 64 | 128
	permitFlag     = 32
	ritualFlag     = 256
	overworldFlag  = 512
	grantedFlag    = 1024
	knownFlag      = 2048
	curtainTicks   = 80
	singleHitLimit = 0.9
	// 限伤：单次伤害封顶为最大生命的 1%。超过上限的伤害不改动账本记录的血量，
	// 由 Java 侧按账本回写生命值覆盖本次伤害，且不触发反作弊。
	perHitLimit = 0.01
)

type key [2]uint64
type state struct {
	HP, Max float32
	Until   int64
	Mode    byte
}
type observation struct {
	X, Y, Z                                        float64
	Dimension, Phase, Social, Action, Frame, Flags int32
	ShownHP, ShownMax                              float32
}
type request struct {
	Sequence                                   uint64
	ID                                         key // stable encounter, never the live entity binding
	Tick                                       int64
	Op                                         byte
	Amount                                     float32
	Seed                                       state
	View                                       observation
	Boss, Instance, Previous, Token, Recipient key
	Slot, Count                                int32
	Description                                [512]byte
}
type reply struct {
	Sequence        uint64
	Result          byte
	State           state
	Revision        uint64
	Progress, Stage int32
	Last            key
}
type encounter struct {
	state
	Boss            key
	Tick            int64
	View            observation
	Stage, Progress int32
	Revision        uint64
	Last            key
	Receipt         *manifest          `json:",omitempty"`
	Claims          map[int32]delivery `json:",omitempty"`
	// Never carry a partial Forge transaction or instance binding through a restart.
	Instance   key   `json:"-"`
	Pending    byte  `json:"-"`
	Checked    bool  `json:"-"`
	LastPulse  int64 `json:"-"`
	Checkpoint int64 `json:"-"`
}

func positive(v float32) bool                        { return v > 0 && !math.IsInf(float64(v), 0) }
func finite(v float32) bool                          { return !math.IsNaN(float64(v)) && !math.IsInf(float64(v), 0) }
func exceedsSingleHitLimit(max, amount float32) bool { return amount > max*singleHitLimit }
func (e *encounter) cheat() byte {
	e.Mode, e.Pending = cheated, 0
	return blocked
}
func (e *encounter) adjudicate(q request) byte {
	if e.Mode != active && e.Mode != curtain {
		return blocked
	}
	if q.View.Flags&incidentFlags != 0 {
		return e.cheat()
	}
	// 改血：非有限的显示血量视作异常；与账本记录值的偏差超过最大生命 50% 按作弊处理，
	// 不超过 50% 只回写账本血量（reply 携带记录值），不提示也不触发反作弊。
	if !finite(q.View.ShownHP) || q.View.ShownHP < e.HP-e.Max*0.5 || q.View.ShownHP > e.HP+e.Max*0.5 {
		return e.cheat()
	}
	switch q.Op {
	case open, observe:
		return allowed
	case pulse:
		// Count only distinct, observed entity ticks. Neither a clock jump nor an
		// uploaded animation frame can complete the curtain.
		if e.Mode == curtain && q.Tick > e.LastPulse && q.View.Flags&permitFlag != 0 && q.View.Action == 8 && q.View.ShownHP == 1 {
			e.Progress = min(curtainTicks, e.Progress+1)
			e.LastPulse = q.Tick
		}
		return allowed
	case deathRequest, unauthorized:
		return e.cheat()
	case finish:
		if e.Mode != curtain || q.View.Action != 8 || q.View.Flags&permitFlag == 0 || q.View.ShownHP != 1 {
			return e.cheat()
		}
		if e.Progress < curtainTicks || q.View.Frame < curtainTicks {
			return blocked
		}
		if q.Slot != deathSlot || !e.reserve(q) {
			return review
		}
		e.HP, e.Mode = 0, dead
		return allowed
	case dismiss:
		e.Mode = dismissed
		return allowed
	case check, checkBlade, checkHeavy:
		e.Pending, e.Checked = 0, false
		if e.Mode != active || q.Tick < e.Until || q.View.Flags&transitionFlag != 0 {
			return blocked
		}
		if !positive(q.Amount) {
			return blocked
		}
		if q.Op == check && exceedsSingleHitLimit(e.Max, q.Amount) {
			return e.cheat()
		}
		e.Pending = spellOrWeapon
		if q.Op == checkBlade {
			e.Pending = authorizedBlade
		}
		if q.Op == checkHeavy {
			e.Pending = authorizedHeavy
		}
		return allowed
	case afterHurt, hit, blade:
		if e.Mode != active || e.Pending == 0 || !positive(q.Amount) {
			return blocked
		}
		if e.Pending != authorizedBlade && e.Pending != authorizedHeavy && exceedsSingleHitLimit(e.Max, q.Amount) {
			return e.cheat()
		}
		if q.Op == afterHurt {
			if e.Checked {
				return blocked
			}
			e.Checked = true
			return allowed
		}
		if !e.Checked || (q.Op == blade) != (e.Pending == authorizedBlade) {
			return blocked
		}
		e.Pending = 0
		// 限伤：单次伤害超过最大生命的 1% 时不改动账本血量，由 Java 侧回写生命值
		// 覆盖本次伤害（不触发反作弊）；不超过上限的伤害照常结算。
		if q.Op != blade && q.Amount > e.Max*perHitLimit {
			return blocked
		}
		hp := e.HP - q.Amount
		if q.Op != blade {
			if e.Stage == 0 {
				hp = max(hp, e.Max*0.66)
			}
			if e.Stage == 1 {
				hp = max(hp, e.Max*0.33)
			}
		}
		if hp >= e.HP {
			return blocked
		}
		e.HP, e.Until = hp, q.Tick+30
		if hp <= 0 {
			e.HP, e.Mode, e.LastPulse, e.Progress = 1, curtain, q.Tick, 0
		}
		return allowed
	}
	return rejected
}
func run(in io.Reader, out io.Writer, storage ...*journal) error {
	w := newWorld()
	if len(storage) > 0 {
		w = storage[0].world
	}
	var sequence uint64
	for {
		var q request
		if err := binary.Read(in, binary.BigEndian, &q); err != nil {
			return err
		}
		sequence++
		if q.Sequence != sequence {
			return io.ErrUnexpectedEOF
		}
		r, err := w.apply(q)
		if err != nil {
			return err
		} // no positive or negative acknowledgement on an uncertain write
		if err = binary.Write(out, binary.BigEndian, r); err != nil {
			return err
		}
	}
}
func serve() error {
	if len(os.Args) != 2 {
		return fmt.Errorf("expected a world directory")
	}
	j, err := openJournal(os.Args[1])
	if err != nil {
		return err
	}
	defer j.close()
	return secureRun(os.Stdin, os.Stdout, j)
}
func main() {
	if err := serve(); err != nil && err != io.EOF {
		fmt.Fprintln(os.Stderr, "EndSustain ledger:", err)
		os.Exit(1)
	}
}
