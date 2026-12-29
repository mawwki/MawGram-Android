package com.exteragram.messenger.maw;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** Per-chat grouping, with the same newest-first indices as the Telegram adapter. */
public abstract class MawFlood<T> {
    private final HashSet<Integer> expanded = new HashSet<>();
    private int[] heads = new int[0], rows = new int[0];
    private int size;

    protected abstract int id(T item);
    protected abstract boolean eligible(T item);
    protected abstract long sender(T item);
    protected abstract int date(T item);

    public static boolean shortText(String text) {
        if (text == null) return false;
        int start = 0, end = text.length();
        while (start < end && Character.isWhitespace(text.charAt(start))) ++start;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) --end;
        if (start == end || end - start > 20) return false;
        int words = 0;
        for (int i = start; i < end; i++) {
            if (!Character.isWhitespace(text.charAt(i)) &&
                    (i == start || Character.isWhitespace(text.charAt(i - 1))) && ++words > 2) return false;
        }
        return true;
    }

    /** 0 for an ordinary message, a positive count for the button, -1 for a spacer. */
    public int row(int index) {
        return index >= 0 && index < size ? rows[index] : 0;
    }

    public boolean expanded(int index) {
        return index >= 0 && index < size && heads[index] != 0 && expanded.contains(heads[index]);
    }

    public boolean toggle(int index, boolean open) {
        if (index < 0 || index >= size || heads[index] == 0) return false;
        return open ? expanded.add(heads[index]) : expanded.remove(heads[index]);
    }

    public boolean rebuild(List<T> messages, int revealId) {
        int count = messages.size();
        if (count > rows.length) {
            int capacity = count + 32;
            rows = Arrays.copyOf(rows, capacity);
            heads = Arrays.copyOf(heads, capacity);
        }
        boolean changed = false;
        for (int i = count; i < size; ++i) changed |= rows[i] != 0;
        size = count;
        for (int oldest = count - 1; oldest >= 0;) {
            T first = messages.get(oldest);
            int newest = oldest;
            boolean reveal = false;
            if (eligible(first)) {
                long author = sender(first);
                int time = date(first);
                while (newest > 0) {
                    T item = messages.get(newest - 1);
                    if (!eligible(item) || sender(item) != author || date(item) < time || date(item) - time > 300) break;
                    reveal |= id(item) == revealId;
                    time = date(item);
                    --newest;
                }
            }
            int head = oldest - newest >= 3 ? id(first) : 0;
            if (head != 0 && reveal) expanded.add(head);
            boolean fold = head != 0 && !expanded.contains(head);
            for (int i = oldest; i >= newest; --i) {
                int row = !fold || i == oldest ? 0 : i == oldest - 1 ? oldest - newest : -1;
                changed |= rows[i] != row || row > 0 && heads[i] != head;
                heads[i] = head;
                rows[i] = row;
            }
            oldest = newest - 1;
        }
        return changed;
    }
}
