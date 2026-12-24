package dev.daniel730.rpgserver.storage;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What is in a chest while the residents work, slot by slot. Nothing changes in the world until the shift ends. */
final class WorkBox<K> {

    /**
     * One kind of item. {@code kind} must compare equal exactly for items that stack together. {@code common}: just
     * the item, at most a bit worn; anything enchanted, named or filled belongs to somebody and is left alone.
     */
    record Good<K>(K kind, Material type, int max, boolean common) { }

    record Stack<K>(Good<K> good, int amount) { }

    /** Category of a warehouse chest, or null. */
    final StorageCategory category;
    private Stack<K>[] slots;

    WorkBox(List<Stack<K>> slots, StorageCategory category) {
        this.slots = array(slots);
        this.category = category;
    }

    @SuppressWarnings("unchecked")
    private static <K> Stack<K>[] array(List<Stack<K>> slots) {
        return slots.toArray(new Stack[0]);
    }

    /** One entry for each slot, null when it is empty. */
    List<Stack<K>> slots() {
        return Arrays.asList(slots);
    }

    Object save() {
        return slots.clone();
    }

    @SuppressWarnings("unchecked")
    void restore(Object saved) {
        slots = ((Stack<K>[]) saved).clone();
    }

    int size() {
        return slots.length;
    }

    int free() {
        return (int) Arrays.stream(slots).filter(s -> s == null).count();
    }

    int count(Material type) {
        return Arrays.stream(slots).filter(s -> is(s, type)).mapToInt(Stack::amount).sum();
    }

    private static boolean is(Stack<?> stack, Material type) {
        return stack != null && stack.good().type() == type && stack.good().common();
    }

    /** Takes up to {@code amount}, from the end of the chest first. */
    List<Stack<K>> take(Material type, int amount) {
        List<Stack<K>> out = new ArrayList<>();
        int left = amount;
        for (int i = slots.length - 1; i >= 0 && left > 0; i--) {
            if (is(slots[i], type)) {
                Stack<K> here = slots[i];
                int n = Math.min(left, here.amount());
                slots[i] = n == here.amount() ? null : new Stack<>(here.good(), here.amount() - n);
                out.add(new Stack<>(here.good(), n));
                left -= n;
            }
        }
        return out;
    }

    /** Returns how many did not fit. */
    int add(Good<K> good, int amount) {
        int left = amount;
        for (boolean empty : new boolean[]{false, true}) {
            for (int i = 0; i < slots.length && left > 0; i++) {
                if (empty ? slots[i] != null : slots[i] == null || !slots[i].good().kind().equals(good.kind())) {
                    continue;
                }
                int had = empty ? 0 : slots[i].amount();
                int n = Math.min(left, good.max() - had);
                if (n > 0) {
                    slots[i] = new Stack<>(good, had + n);
                    left -= n;
                }
            }
        }
        return left;
    }
}
