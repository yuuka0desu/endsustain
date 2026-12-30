package main

import (
	"bytes"
	"maps"
	"math"
	"unicode/utf8"
)

const (
	deathSlot  = -2
	rewardSlot = -1
)

// A slot is an entitlement, not an attempt. Changing the claim UUID or the
// recipient cannot create another entitlement. A receipt binds all original units.
type manifest struct {
	Recipient   key
	Count       int32
	Description string
}
type delivery struct {
	Token  key
	Items  manifest
	Result byte
}

func (q request) manifest() manifest {
	return manifest{q.Recipient, q.Count, string(bytes.TrimRight(q.Description[:], "\x00"))}
}
func (m manifest) valid() bool {
	return m.Count > 0 && m.Count <= 64 && m.Description != "" && utf8.ValidString(m.Description)
}
func (e *encounter) reserve(q request) bool {
	m := q.manifest()
	if !m.valid() || q.Token == (key{}) || q.Slot != deathSlot && m.Recipient == (key{}) {
		return false
	}
	if _, ok := e.Claims[q.Slot]; ok {
		return false
	}
	for _, d := range e.Claims {
		if d.Token == q.Token {
			return false
		}
	}
	if e.Claims == nil {
		e.Claims = make(map[int32]delivery)
	} else {
		e.Claims = maps.Clone(e.Claims)
	}
	e.Claims[q.Slot] = delivery{q.Token, m, reserved}
	return true
}
func (e *encounter) settle(q request) byte {
	m := q.manifest()
	if q.Op == receipt {
		if !m.valid() || m.Recipient == (key{}) || e.Receipt != nil && *e.Receipt != m {
			return review
		}
		if e.Stage < 0 {
			return review
		}
		if e.Mode != dismissed && e.Mode != dead && e.Receipt == nil {
			e.Receipt = &m
		}
		return allowed
	}
	if d, ok := e.Claims[q.Slot]; ok {
		if d.Token != q.Token || d.Items != m {
			return review
		}
		if q.Op == ack && d.Result == reserved {
			e.Claims = maps.Clone(e.Claims)
			d.Result = executed
			e.Claims[q.Slot] = d
			return allowed
		}
		// Re-querying an existing reservation is never another grant.
		return d.Result
	}
	if q.Op == query {
		return missing
	}
	if q.Op != claim {
		return review
	}
	if q.Slot == rewardSlot {
		if e.Mode != dead || e.Claims[deathSlot].Result != reserved || q.Instance != e.Instance || q.Instance == (key{}) {
			return review
		}
	} else if q.Slot < 0 || e.Mode != cheated || e.Receipt == nil || m != *e.Receipt || q.Slot >= m.Count {
		return review
	}
	if !e.reserve(q) {
		return review
	}
	return allowed
}

type world struct {
	fights     map[key]encounter
	byBoss     map[key]key
	operations map[key]key
	persist    func(key, encounter) error
}

func newWorld() *world {
	return &world{fights: make(map[key]encounter), byBoss: make(map[key]key), operations: make(map[key]key)}
}
func (w *world) index(id key, e encounter) {
	w.byBoss[e.Boss] = id
	w.fights[id] = e
	if e.Last != (key{}) {
		w.operations[e.Last] = id
	}
}
func (e encounter) response(q request, code byte) reply {
	return reply{q.Sequence, code, e.state, e.Revision, e.Progress, e.Stage, e.Last}
}
func initial(q request) (encounter, bool) {
	s := q.Seed
	if q.View.Flags&(grantedFlag|knownFlag) != 0 || !positive(s.Max) || !positive(s.HP) || s.HP > s.Max || s.Mode > curtain || s.Until < 0 || s.Until > q.Tick+30 {
		return encounter{}, false
	}
	e := encounter{state: s, Boss: q.Boss, Stage: -1, Tick: q.Tick, LastPulse: q.Tick}
	if q.View.Flags&ritualFlag != 0 {
		switch {
		case q.View.Flags&endFlag != 0:
			e.Stage = 0
		case q.View.Flags&netherFlag != 0:
			e.Stage = 1
		case q.View.Flags&overworldFlag != 0:
			e.Stage = 2
		default:
			return encounter{}, false
		}
		if q.View.Phase != e.Stage {
			return encounter{}, false
		}
	}
	if s.Mode == curtain && (s.HP != 1 || q.View.Flags&permitFlag == 0 || q.View.Action != 8) {
		return encounter{}, false
	}
	return e, true
}
func (e *encounter) bind(q request) bool {
	if e.Instance != (key{}) && e.Instance != q.Instance && e.Instance != q.Previous {
		return false
	}
	if e.Stage >= 0 && e.Mode <= curtain {
		flags := q.View.Flags
		switch {
		case e.Stage == 0 && flags&netherFlag != 0 && e.HP <= e.Max*0.66:
			e.Stage = 1
		case e.Stage == 1 && flags&overworldFlag != 0 && e.HP <= e.Max*0.33:
			e.Stage = 2
		case e.Stage == 0 && flags&endFlag != 0, e.Stage == 1 && flags&netherFlag != 0, e.Stage == 2 && flags&overworldFlag != 0:
		default:
			return false
		}
	}
	// Restoring level.dat must not reset immunity or advance the death animation.
	if q.Tick < e.Tick {
		e.Until = q.Tick + max(0, e.Until-e.Tick)
	}
	e.Instance, e.Pending, e.Checked, e.LastPulse = q.Instance, 0, false, q.Tick
	return true
}

// JSON cannot encode NaN/Inf. Preserve their presence in the audit flags, not
// the numeric payload. Adjudication still sees the original observation.
func recorded(v observation) observation {
	for i, p := range []*float64{&v.X, &v.Y, &v.Z} {
		if math.IsNaN(*p) || math.IsInf(*p, 0) {
			*p = 0
			v.Flags |= 1 << (20 + i)
		}
	}
	for i, p := range []*float32{&v.ShownHP, &v.ShownMax} {
		if math.IsNaN(float64(*p)) || math.IsInf(float64(*p), 0) {
			*p = 0
			v.Flags |= 1 << (23 + i)
		}
	}
	return v
}
func (w *world) apply(q request) (reply, error) {
	old, exists := w.fights[q.ID]
	e := old
	deny := func(code byte) (reply, error) { return old.response(q, code), nil }
	if q.ID == (key{}) || q.Boss == (key{}) || q.Tick < 0 || q.Tick > math.MaxInt64-30 || q.Op > query {
		return deny(rejected)
	}
	if id, seen := w.byBoss[q.Boss]; seen && id != q.ID || exists && old.Boss != q.Boss {
		return deny(review)
	}
	if !exists && q.Op != open {
		return deny(missing)
	}
	if q.Op >= receipt {
		was := e.Claims[q.Slot]
		code := e.settle(q)
		if e.Receipt == old.Receipt && e.Claims[q.Slot] == was {
			return deny(code)
		}
		return w.commit(q, e, code)
	}
	if q.Instance == (key{}) {
		return deny(rejected)
	}
	if q.Op == release {
		if e.Instance != q.Instance {
			return deny(blocked)
		}
		e.Instance, e.Pending, e.Checked = key{}, 0, false
		if e.Mode > curtain {
			w.fights[q.ID] = e
			return e.response(q, allowed), nil
		}
		return w.commit(q, e, allowed)
	}
	if q.Op == open {
		if !exists {
			var ok bool
			if e, ok = initial(q); !ok {
				return deny(review)
			}
		} else if q.View.Flags&grantedFlag != 0 && e.Mode <= curtain {
			return deny(review)
		}
		if e.Mode > curtain {
			return deny(blocked) // Never reopen the death callback on a restored entity.
		}
		if !e.bind(q) {
			return deny(review)
		}
		if exists {
			// First restore the confirmed snapshot. A stale entity snapshot isn't a live health write.
			q.View.ShownHP = e.HP
		}
	} else if q.Instance != e.Instance || q.Tick < e.Tick {
		return deny(review)
	}
	if q.Token != (key{}) {
		if _, seen := w.operations[q.Token]; seen {
			return deny(replay)
		}
	}
	if q.Tick != e.Tick {
		e.Pending = 0
		e.Checked = false
	}
	e.Tick, e.View = q.Tick, recorded(q.View)
	code := e.adjudicate(q)
	if code == review || code == rejected {
		return deny(code)
	}
	// Only authoritative state changes force a write. Checkpoint the remaining
	// observation data periodically; at worst a crash repeats a few visual ticks.
	if !exists || e.state != old.state || e.Stage != old.Stage || e.Progress != old.Progress && e.Progress%10 == 0 || e.Tick-e.Checkpoint >= 1200 || e.Tick < old.Tick {
		return w.commit(q, e, code)
	}
	w.fights[q.ID] = e
	return e.response(q, code), nil
}
func (w *world) commit(q request, e encounter, code byte) (reply, error) {
	e.Revision++
	e.Checkpoint = e.Tick
	if q.Op < receipt && q.Op != open && q.Op != release && q.Op != pulse && q.Op != observe {
		e.Last = q.Token
	}
	if w.persist != nil {
		if err := w.persist(q.ID, e); err != nil {
			return reply{}, err
		}
	}
	w.index(q.ID, e)
	return e.response(q, code), nil
}
