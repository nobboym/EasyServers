package easyservers;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class WaitingLineTest {
    private static final UUID A = new UUID(0, 4);
    private static final UUID B = new UUID(0, 3);
    private static final UUID C = new UUID(0, 2);
    private static final UUID D = new UUID(0, 1);

    public static void main(String[] args) {
        ordersAndDeduplicates();
        preservesArrivalAcrossRankChanges();
        distinguishesIdenticalValues();
        rejectsNulls();
        calculatesSeats();
        System.out.println("WaitingLine tests passed");
    }

    private static void ordersAndDeduplicates() {
        WaitingLine<String> line = new WaitingLine<>();
        equal(0, line.size());
        equal(null, line.peek());
        equal(null, line.get(A));
        equal(null, line.remove(A));
        equal(0, line.position(A));
        line.add(A, "a", 0);
        line.add(B, "b", Integer.MAX_VALUE);
        line.add(C, "c", 0);
        line.add(D, "d", Integer.MIN_VALUE);
        line.add(new UUID(0, 4), "replacement", Integer.MAX_VALUE);
        equal(4, line.size());
        equal("a", line.get(A));
        equal("b", line.peek());
        equal(1, line.position(B));
        equal(2, line.position(A));
        equal(3, line.position(C));
        equal(4, line.position(D));
        List<String> snapshot = line.snapshot();
        equal(List.of("b", "a", "c", "d"), snapshot);
        expect(UnsupportedOperationException.class, () -> snapshot.add("other"));
        equal("b", line.remove(B));
        equal(null, line.remove(B));
        equal(0, line.position(B));
        equal("a", line.peek());
        equal(1, line.position(A));
        equal(List.of("b", "a", "c", "d"), snapshot);
        equal(List.of("a", "c", "d"), line.snapshot());
    }

    private static void preservesArrivalAcrossRankChanges() {
        WaitingLine<String> line = new WaitingLine<>();
        line.add(A, "a", -10);
        line.add(B, "b", 20);
        line.add(C, "c", 10);
        line.reprioritize(value -> value.equals("b") ? -1 : 7);
        equal(List.of("a", "c", "b"), line.snapshot());
        equal(2, line.position(C));
        line.reprioritize(value -> 0);
        equal(List.of("a", "b", "c"), line.snapshot());
        line.remove(A);
        line.add(A, "a2", 100);
        line.reprioritize(value -> 0);
        equal(List.of("b", "c", "a2"), line.snapshot());
        expect(
                IllegalStateException.class,
                () ->
                        line.reprioritize(value -> {
                            if (value.equals("c")) {
                                throw new IllegalStateException();
                            }
                            return 5;
                        }));
        equal(List.of("b", "c", "a2"), line.snapshot());
        equal("b", line.remove(B));
        equal("c", line.remove(C));
        equal("a2", line.remove(A));
        equal(0, line.size());
        equal(null, line.peek());
    }

    private static void distinguishesIdenticalValues() {
        WaitingLine<String> line = new WaitingLine<>();
        line.add(A, "same", 1);
        line.add(B, "same", 1);
        equal(2, line.position(B));
        equal("same", line.remove(A));
        equal(1, line.position(B));
        equal(List.of("same"), line.snapshot());
    }

    private static void rejectsNulls() {
        WaitingLine<String> line = new WaitingLine<>();
        expect(NullPointerException.class, () -> line.add(A, null, 0));
        expect(NullPointerException.class, () -> line.add(null, "a", 0));
        expect(NullPointerException.class, () -> line.get(null));
        expect(NullPointerException.class, () -> line.remove(null));
        expect(NullPointerException.class, () -> line.position(null));
        expect(NullPointerException.class, () -> line.reprioritize(null));
        equal(0, line.size());
    }

    private static void calculatesSeats() {
        equal(Integer.MAX_VALUE, WaitingLine.seats(-1, 200, 300, 10));
        equal(0, WaitingLine.seats(0, 0, 0, 0));
        equal(3, WaitingLine.seats(10, 5, 2, 2));
        equal(3, WaitingLine.seats(10, 2, 5, 2));
        equal(0, WaitingLine.seats(10, 8, 8, 2));
        equal(0, WaitingLine.seats(10, 11, 0, 0));
        equal(10, WaitingLine.seats(10, -1, -2, -3));
        equal(0, WaitingLine.seats(1, Integer.MAX_VALUE, 0, Integer.MAX_VALUE));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }

    private static void expect(Class<? extends RuntimeException> error, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            if (error.isInstance(ex)) {
                return;
            }
            throw ex;
        }
        throw new AssertionError("Expected " + error.getName());
    }
}
