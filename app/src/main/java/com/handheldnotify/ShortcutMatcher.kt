package com.handheldnotify

/**
 * Decides, button event by button event, whether the shortcut was just pressed. Plain logic
 * with no Android types, so it can be unit-tested; [ShortcutService] feeds it.
 *
 * The shortcut fires on the press that completes it (all its buttons held, in any order).
 * That last press is hidden from the app in front, together with its repeats and release;
 * everything else passes through untouched.
 */
class ShortcutMatcher(private val staleMs: Long = 30_000L) {

    enum class Verdict {
        /** Not ours: let the event through. */
        PASS,

        /** Part of a press already taken as the shortcut: hide it. */
        SWALLOW,

        /** The shortcut was completed by this press: hide it and act. */
        FIRE,
    }

    /** Buttons held right now, with the time of their last event. */
    private val held = HashMap<Int, Long>()

    /** Buttons whose press was taken as the shortcut. */
    private val swallowed = HashSet<Int>()

    fun reset() {
        held.clear()
        swallowed.clear()
    }

    /**
     * @param down true for a press (or its auto-repeat), false for a release
     * @param repeat true when [down] is an auto-repeat of a held button
     * @param now a monotonic clock, in milliseconds
     */
    fun onKey(code: Int, down: Boolean, repeat: Boolean, now: Long, shortcut: List<Int>): Verdict {
        if (down) {
            held[code] = now
        } else {
            held.remove(code)
            if (swallowed.remove(code)) return Verdict.SWALLOW
        }
        if (code in swallowed) return Verdict.SWALLOW
        if (shortcut.isEmpty() || !down || repeat || code !in shortcut) return Verdict.PASS
        // A release that never arrived must not count as "still held" for ever.
        held.entries.removeAll { now - it.value > staleMs }
        if (!held.keys.containsAll(shortcut)) return Verdict.PASS
        swallowed.add(code)
        return Verdict.FIRE
    }
}
