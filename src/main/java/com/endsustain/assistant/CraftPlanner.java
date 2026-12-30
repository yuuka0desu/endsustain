package com.endsustain.assistant;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** One bounded, read-only search. T is a count-free, exact item identity, not a tag alternative. */
final class CraftPlanner<T> {
    static final int MAX_BATCHES = 64, MAX_STEPS = 256, MAX_INPUTS = 1024, MAX_DEPTH = 12;
    private static final int MAX_BRANCHES = 8192, MAX_TESTS = 400_000;

    record Amount<T>(T item, int count) {
        Amount {
            if (item == null || count < 1) throw new IllegalArgumentException("Invalid amount");
        }
    }
    record Yield<T>(Amount<T> output, List<Amount<T>> remainders) {}
    record Rule<T>(String id, String station, T advertised, List<Predicate<T>> needs,
                   Function<List<T>, Yield<T>> assemble) {}
    record Step<T>(Rule<T> rule, List<T> inputs, Yield<T> result, boolean terminal) {}
    record Plan<T>(List<Amount<T>> debit, List<Step<T>> steps, List<Amount<T>> surplus) {}

    private final Map<T, Integer> stock = new LinkedHashMap<>();
    private final Map<T, Integer> used = new LinkedHashMap<>(), extra = new LinkedHashMap<>();
    private final List<Step<T>> steps = new ArrayList<>();
    private final Function<Predicate<T>, List<Rule<T>>> recipes;
    private final Map<Predicate<T>, List<Rule<T>>> producers = new IdentityHashMap<>();
    private final Map<Predicate<T>, List<T>> matchingStock = new IdentityHashMap<>();
    private final List<Runnable> undo = new ArrayList<>();
    private int tests, branches, units;
    private boolean limited;

    CraftPlanner(List<Amount<T>> inventory, Function<Predicate<T>, List<Rule<T>>> recipes) {
        this.recipes = recipes;
        for (var stack : inventory) stock.merge(stack.item, Math.min(MAX_INPUTS, stack.count),
                (a, b) -> Math.min(MAX_INPUTS, a + b));
    }

    boolean limited() { return limited; }

    private final class Frame {
        final Rule<T> rule;
        final Task destination;
        final List<T> inputs;
        Frame(Rule<T> rule, Task destination) {
            this.rule = rule;
            this.destination = destination;
            inputs = new ArrayList<>(Collections.nCopies(rule.needs.size(), null));
        }
    }

    // A null need closes the frame. The immutable task chain is shared by alternative branches.
    private final class Task {
        final Predicate<T> need;
        final Frame frame;
        final int slot;
        final Task next;
        Task(Predicate<T> need, Frame frame, int slot, Task next) {
            this.need = need;
            this.frame = frame;
            this.slot = slot;
            this.next = next;
        }
    }

    /** Explicit choice points avoid Java stack growth across siblings and batches. */
    private final class Choice {
        final Task task;
        final int mark = undo.size();
        final List<T> available = new ArrayList<>();
        int index;
        Iterator<Rule<T>> alternatives;

        Choice(Task task) {
            this.task = task;
            if (task.frame == null) return; // an order must produce new items, never withdraw its target
            for (var entry : extra.entrySet())
                if (entry.getValue() > 0 && test(task.need, entry.getKey()) && !ancestor(entry.getKey())) available.add(entry.getKey());
            for (T item : matching(task.need)) {
                if (extra.getOrDefault(item, 0) == 0 && remaining(item) > 0 && !ancestor(item)) available.add(item);
            }
        }

        // Do not unpack an existing block just to repack it as the requested block.
        private boolean ancestor(T item) {
            for (Frame frame = task.frame; frame != null; frame = frame.destination.frame)
                if (frame.rule.advertised.equals(item)) return true;
            return false;
        }

        boolean advance() {
            rollback(mark);
            if (index < available.size()) {
                T item = available.get(index++);
                if (extra.getOrDefault(item, 0) > 0) change(extra, item, -1);
                else {
                    if (units == MAX_INPUTS) { limited = true; return false; }
                    units++;
                    undo.add(() -> units--);
                    change(used, item, 1);
                }
                task.frame.inputs.set(task.slot, item);
                pending = task.next;
                return true;
            }
            if (alternatives == null) {
                var options = new ArrayList<>(producers.computeIfAbsent(task.need, recipes));
                options.removeIf(rule -> blocked(rule, task.frame));
                if (options.size() > 1) {
                    // Prefer a recipe whose inputs already exist. Compute costs once, not per comparison.
                    var cost = new IdentityHashMap<Rule<T>, Integer>();
                    for (var option : options) cost.put(option, missing(option));
                    options.sort(Comparator.comparingInt(cost::get));
                }
                alternatives = options.iterator();
            }
            if (!alternatives.hasNext()) return false;
            var frame = new Frame(alternatives.next(), task);
            pending = new Task(null, frame, -1, task.next);
            List<Integer> slots = new ArrayList<>();
            for (int i = 0; i < frame.inputs.size(); i++) slots.add(i);
            // Prefer a producible sibling before a missing input: its remainder can fill the latter.
            // Reserve scarce exact choices before broad tags, preserving original assembly order.
            int[] rank = new int[slots.size()];
            for (int slot : slots) {
                var need = frame.rule.needs.get(slot);
                rank[slot] = matching(need).size();
                if (rank[slot] == 0 && slots.size() > 1 && producers.computeIfAbsent(need, recipes).isEmpty())
                    rank[slot] = Integer.MAX_VALUE;
            }
            slots.sort(Comparator.comparingInt(i -> rank[i]));
            for (int i = slots.size() - 1; i >= 0; i--) {
                int slot = slots.get(i);
                pending = new Task(frame.rule.needs.get(slot), frame, slot, pending);
            }
            return true;
        }
    }

    private Task pending;

    Plan<T> plan(Predicate<T> target, int batches) {
        if (batches < 1 || batches > MAX_BATCHES) return null;
        for (int i = 0; i < batches; i++) pending = new Task(target, null, -1, pending);
        Deque<Choice> choices = new ArrayDeque<>();
        while (pending != null) {
            if (pending.need != null) choices.push(new Choice(pending));
            else if (finish(pending.frame)) {
                pending = pending.next;
                continue;
            }
            while (true) {
                if (choices.isEmpty()) return null;
                if (++branches > MAX_BRANCHES || tests > MAX_TESTS) { limited = true; return null; }
                if (choices.peek().advance()) break;
                choices.pop();
            }
        }
        if (tests > MAX_TESTS) { limited = true; return null; }
        return new Plan<>(amounts(used), List.copyOf(steps), amounts(extra));
    }

    /** Reassemble in topological order using only the exact extracted units and preceding yields.
     * Terminal products are sealed, never fed back to satisfy the next batch. */
    static <T> List<Amount<T>> replay(Plan<T> plan, List<T> actual) {
        var pool = new LinkedHashMap<T, Integer>();
        var available = new HashMap<T, ArrayDeque<T>>();
        for (var item : actual) {
            pool.merge(item, 1, Integer::sum);
            available.computeIfAbsent(item, k -> new ArrayDeque<>()).add(item);
        }
        var expected = new LinkedHashMap<T, Integer>();
        for (var debit : plan.debit) expected.merge(debit.item, debit.count, Integer::sum);
        if (!expected.equals(pool)) return null;
        var delivery = new LinkedHashMap<T, Integer>();
        for (var step : plan.steps) {
            if (step.inputs.size() != step.rule.needs.size()) return null;
            var inputs = new ArrayList<T>();
            for (int i = 0; i < step.inputs.size(); i++) {
                T key = step.inputs.get(i);
                var queue = available.get(key);
                if (queue == null || queue.isEmpty()) return null;
                T unit = queue.removeFirst();
                if (!step.rule.needs.get(i).test(unit)) return null;
                inputs.add(unit);
            }
            var made = step.rule.assemble.apply(inputs);
            if (!step.result.equals(made)) return null;
            if (step.terminal) delivery.merge(made.output.item, made.output.count, Integer::sum);
            else deposit(available, made.output);
            for (var rest : made.remainders) deposit(available, rest);
        }
        pool.clear();
        available.forEach((key, queue) -> { if (!queue.isEmpty()) pool.put(queue.peek(), queue.size()); });
        expected.clear();
        for (var rest : plan.surplus) expected.merge(rest.item, rest.count, Integer::sum);
        if (!expected.equals(pool) || delivery.isEmpty()) return null;
        pool.forEach((item, count) -> delivery.merge(item, count, Integer::sum));
        return amounts(delivery);
    }

    private static <T> void deposit(Map<T, ArrayDeque<T>> available, Amount<T> stack) {
        var queue = available.computeIfAbsent(stack.item, k -> new ArrayDeque<>());
        for (int i = 0; i < stack.count; i++) queue.addFirst(stack.item);
    }

    private boolean blocked(Rule<T> rule, Frame parent) {
        if (rule.needs.isEmpty() || rule.needs.size() > 9) return true;
        int depth = 1;
        for (; parent != null; parent = parent.destination.frame) {
            if (++depth > MAX_DEPTH) { limited = true; return true; }
            if (parent.rule.advertised.equals(rule.advertised)) return true;
        }
        if (steps.size() + depth > MAX_STEPS) { limited = true; return true; }
        return false;
    }

    private boolean finish(Frame frame) {
        List<T> inputs = List.copyOf(frame.inputs);
        Yield<T> result = frame.rule.assemble.apply(inputs);
        if (result == null || !test(frame.destination.need, result.output.item)
                || result.output.count > 64 || result.remainders.size() > 9
                || result.remainders.stream().anyMatch(stack -> stack.count > 64)) return false;
        var dst = frame.destination;
        if (dst.frame != null) {
            dst.frame.inputs.set(dst.slot, result.output.item);
            if (result.output.count > 1) change(extra, result.output.item, result.output.count - 1);
        }
        for (var rest : result.remainders) change(extra, rest.item, rest.count);
        steps.add(new Step<>(frame.rule, inputs, result, dst.frame == null));
        undo.add(() -> steps.remove(steps.size() - 1));
        return true;
    }

    /** Rank alternatives with a local ledger. One stocked item cannot make all nine slots look free. */
    private int missing(Rule<T> rule) {
        int missing = 0;
        Map<T, Integer> reserved = new HashMap<>();
        for (var need : rule.needs) {
            T selected = null;
            for (T item : matching(need)) {
                if (remaining(item) + extra.getOrDefault(item, 0) > reserved.getOrDefault(item, 0)) {
                    selected = item;
                    break;
                }
            }
            if (selected == null) for (var e : extra.entrySet()) {
                T item = e.getKey();
                if (!stock.containsKey(item) && e.getValue() > reserved.getOrDefault(item, 0) && test(need, item)) {
                    selected = item;
                    break;
                }
            }
            if (selected == null) missing++;
            else reserved.merge(selected, 1, Integer::sum);
        }
        return missing;
    }

    private boolean test(Predicate<T> need, T item) {
        return ++tests <= MAX_TESTS && need.test(item);
    }
    private List<T> matching(Predicate<T> need) {
        return matchingStock.computeIfAbsent(need, k -> stock.keySet().stream().filter(t -> test(k, t)).toList());
    }
    private int remaining(T item) { return stock.get(item) - used.getOrDefault(item, 0); }
    private void change(Map<T, Integer> map, T item, int delta) {
        Integer before = map.get(item);
        undo.add(() -> { if (before == null) map.remove(item); else map.put(item, before); });
        map.merge(item, delta, Integer::sum);
    }
    private void rollback(int mark) {
        while (undo.size() > mark) undo.remove(undo.size() - 1).run();
    }
    private static <T> List<Amount<T>> amounts(Map<T, Integer> map) {
        return map.entrySet().stream().filter(e -> e.getValue() > 0)
                .map(e -> new Amount<>(e.getKey(), e.getValue())).toList();
    }
}
