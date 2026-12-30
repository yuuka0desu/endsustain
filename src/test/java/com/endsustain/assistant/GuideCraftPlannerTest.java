package com.endsustain.assistant;

import java.util.*;
import java.util.function.Predicate;
import static com.endsustain.assistant.CraftPlanner.*;

/** JDK 17 only. Exercises the same choice stack, batch ledger and order gate as the server. */
public final class GuideCraftPlannerTest {
    private static int checks;
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
    private static Amount<String> a(String item, int count) { return new Amount<>(item, count); }
    private static Predicate<String> need(String spec) { return Arrays.asList(spec.split("/"))::contains; }
    private static Rule<String> rule(String name, int count, String... needs) {
        return new Rule<>(name, "table", name, Arrays.stream(needs).map(GuideCraftPlannerTest::need).toList(),
                inputs -> new Yield<>(a(name, count), List.of()));
    }
    private static CraftPlanner<String> planner(List<Amount<String>> stock, List<Rule<String>> book) {
        return new CraftPlanner<>(stock, need -> book.stream().filter(r -> need.test(r.advertised())).toList());
    }
    private static List<String> expand(List<Amount<String>> items) {
        List<String> result = new ArrayList<>();
        items.forEach(a -> result.addAll(Collections.nCopies(a.count(), a.item())));
        return result;
    }
    private static void batches() {
        var recipes = List.of(rule("plank", 4, "log"), rule("stick", 4, "plank", "plank"),
                rule("torch", 4, "stick", "coal/charcoal"));
        var stock = List.of(a("log", 1), a("coal", 2), a("coal", 2), a("charcoal", 1));
        var plan = planner(stock, recipes).plan(need("torch"), 5);
        check(plan != null && plan.steps().size() == 8, "multiple levels and non-unit recipe yields");
        check(plan.steps().get(0).rule().id().equals("plank") && plan.steps().get(1).rule().id().equals("stick"), "postorder");
        check(plan.debit().equals(List.of(a("log", 1), a("coal", 4), a("charcoal", 1))), "aggregate slots, one ledger");
        check(plan.surplus().equals(List.of(a("stick", 3))), "cross-batch leftovers");
        check(stock.get(0).count() == 1 && stock.get(1).count() == 2, "preview is pure");
        var actual = expand(plan.debit());
        Collections.reverse(actual);
        check(replay(plan, actual).equals(List.of(a("torch", 20), a("stick", 3))), "final only plus unspent surplus");
        actual.remove(0);
        check(replay(plan, actual) == null, "short extraction");
        actual.add("coal");
        check(replay(plan, actual) == null, "different input");
        check(planner(stock, recipes).plan(need("torch"), 6) == null, "no double spend");
        check(planner(stock, recipes).plan(need("torch"), 0) == null, "zero");
        check(planner(stock, recipes).plan(need("torch"), MAX_BATCHES + 1) == null, "batch cap");
        var many = planner(List.of(a("iron", 576)), List.of(rule("block", 1, Collections.nCopies(9, "iron").toArray(String[]::new))))
                .plan(need("block"), 64);
        check(many != null && replay(many, expand(many.debit())).equals(List.of(a("block", 64))), "576 leaves");
    }
    private static void alternatives() {
        var stock = List.of(a("A", 1), a("B", 1));
        var result = planner(stock, List.of(rule("x", 1, "A/B", "A"))).plan(need("x"), 1);
        check(result.steps().get(0).inputs().equals(List.of("B", "A")), "overlapping tag keeps grid order");
        var branch = List.of(rule("x", 1, "left", "right"), rule("left", 2, "A"), rule("left", 1, "B"), rule("right", 1, "A"));
        var plan = planner(stock, branch).plan(need("x"), 1);
        check(plan != null && plan.surplus().isEmpty() && plan.steps().size() == 3, "rollback failed sibling and its surplus");
        check(replay(plan, List.of("A", "B")).equals(List.of(a("x", 1))), "branch replay");
        var withSpare = planner(List.of(a("A", 1), a("left", 1)), branch).plan(need("x"), 1);
        check(withSpare.steps().size() == 2, "use existing intermediate first");
        var enough = planner(stock, List.of(rule("out", 1, "A", "A"), rule("out", 1, "B"), rule("A", 1, "B")))
                .plan(need("out"), 1);
        check(enough.steps().size() == 1 && enough.debit().equals(List.of(a("B", 1))),
                "prefer a complete alternative over paying twice for one stocked unit");
        var cycle = List.of(rule("A", 1, "B"), rule("B", 1, "A"));
        check(planner(List.of(), cycle).plan(need("A"), 1) == null, "cycle");
        check(planner(stock.subList(0, 1), cycle).plan(need("A"), 1) == null, "existing target cannot seed circular conversion");
        check(planner(stock, List.of(rule("A", 2, "A"))).plan(need("A"), 1) == null, "self loop");
        check(planner(stock, List.of(rule("free", 1))).plan(need("free"), 1) == null, "empty recipe");
        var deep = new ArrayList<Rule<String>>();
        for (int i = 0; i < MAX_DEPTH + 1; i++) deep.add(rule("s" + i, 1, "s" + (i + 1)));
        var limited = planner(List.of(a("s" + (MAX_DEPTH + 1), 1)), deep);
        check(limited.plan(need("s0"), 1) == null && limited.limited(), "bounded depth");
        check(planner(List.of(a("s" + MAX_DEPTH, 1)), deep).plan(need("s0"), 1) != null, "depth boundary");
    }
    private static void remainder() {
        boolean[] changed = {false};
        var recipe = new Rule<String>("cut", "table", "slice", List.of(need("knife"), need("fruit")),
                inputs -> new Yield<>(a("slice", 2), changed[0] ? List.of() : List.of(a("knife", 1))));
        var stock = List.of(a("knife", 1), a("fruit", 4));
        var plan = planner(stock, List.of(recipe)).plan(need("slice"), 4);
        check(plan.debit().equals(stock), "one reusable tool");
        check(replay(plan, expand(stock)).equals(List.of(a("slice", 8), a("knife", 1))), "one tool returned");
        changed[0] = true;
        check(replay(plan, expand(stock)) == null, "remainder changed after extraction");
        var wrong = new Rule<String>("A", "table", "A", List.of(need("fruit")), inputs -> new Yield<>(a("B", 1), List.of()));
        check(planner(stock, List.of(wrong)).plan(need("A"), 1) == null, "actual assembly must match goal");
        var dough = new Rule<String>("dough", "table", "dough", List.of(need("milk")),
                inputs -> new Yield<>(a("dough", 1), List.of(a("bucket", 1))));
        var siblings = planner(List.of(a("milk", 1)), List.of(rule("meal", 1, "bucket", "dough"), dough))
                .plan(need("meal"), 1);
        check(siblings != null && replay(siblings, List.of("milk")).equals(List.of(a("meal", 1))),
                "a later grid slot can supply the earlier slot's container");
        var seen = new ArrayList<String>();
        var real = new Rule<String>("use", "table", "out", List.of(need("fruit")), inputs -> {
            seen.add(inputs.get(0));
            return new Yield<>(a("out", 1), List.of());
        });
        var use = planner(stock, List.of(real)).plan(need("out"), 1);
        var extracted = new String("fruit");
        check(replay(use, List.of(extracted)) != null && seen.get(1) == extracted, "reassemble with actual, not preview, data");
    }
    private static void orders() {
        var orders = new GuideOrders<String, String>();
        String one = orders.issue("p", 0, "flow");
        check(orders.consume("other", one, 1) == null && orders.consume("p", "other", 1) == null, "bound to player and token");
        check(orders.consume("p", one, 1).equals("flow") && orders.consume("p", one, 2) == null, "exactly once");
        String two = orders.issue("p", 50, "old");
        String three = orders.issue("p", 51, "new");
        check(orders.consume("p", two, 51) == null, "replaced");
        orders.consume("p", three, 52); // cancel does not run the proposal
        check(orders.consume("p", three, 53) == null, "cancelled");
        check(orders.consume("p", orders.issue("p", 1, "old"), 1 + GuideOrders.TTL) == null, "expired");
        var last = orders.issue("p", 1, "flow");
        orders.clear("p");
        check(orders.consume("p", last, 2) == null, "logout or dimension change");
    }
    public static void main(String[] args) {
        batches(); alternatives(); remainder(); orders();
        System.out.println("GuideCraftPlannerTest passed: " + checks + " checks");
    }
}
