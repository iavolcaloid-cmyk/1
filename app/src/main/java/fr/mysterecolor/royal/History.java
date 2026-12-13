package fr.mysterecolor.royal;

import java.util.ArrayDeque;

/** Undo/redo of strokes, bounded in memory. */
final class History {
    static final class Step {
        int[] index = new int[1024];
        byte[] before = new byte[1024], after = new byte[1024];
        int count;

        void add(int i, byte b, byte a) {
            if (count == index.length) {
                int n = count * 2;
                index = java.util.Arrays.copyOf(index, n);
                before = java.util.Arrays.copyOf(before, n);
                after = java.util.Arrays.copyOf(after, n);
            }
            index[count] = i;
            before[count] = b;
            after[count] = a;
            count++;
        }
    }

    private static final long LIMIT = 6_000_000; // changed pixels kept for undo
    private final ArrayDeque<Step> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private Step current;
    private long total;

    void begin() {
        if (current == null) current = new Step();
    }

    void record(int i, byte before, byte after) {
        if (current == null) current = new Step();
        current.add(i, before, after);
    }

    int currentSize() {
        return current == null ? 0 : current.count;
    }

    void end() {
        if (current == null) return;
        if (current.count > 0) {
            undo.push(current);
            total += current.count;
            redo.clear();
            while (total > LIMIT && undo.size() > 1) total -= undo.removeLast().count;
        }
        current = null;
    }

    Step abort() {
        Step s = current;
        current = null;
        return s;
    }

    Step undo() {
        end();
        Step s = undo.poll();
        if (s != null) {
            total -= s.count;
            redo.push(s);
        }
        return s;
    }

    Step redo() {
        Step s = redo.poll();
        if (s != null) {
            undo.push(s);
            total += s.count;
        }
        return s;
    }
}
