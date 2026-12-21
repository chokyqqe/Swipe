package org.example.swipe

enum class ReviewDecision { KEEP, QUEUE_DELETE }

/** Holds review decisions only; never accesses media. Confine instances to the UI thread. */
class ReviewState private constructor(
    private val decisions: LinkedHashMap<String, ReviewDecision>,
    private val history: ArrayList<Change>,
) {
    constructor() : this(linkedMapOf(), arrayListOf())

    private data class Change(val id: String, val before: ReviewDecision?, val after: ReviewDecision?)

    val undoDepth: Int get() = history.size
    val decisionCount: Int get() = decisions.size
    fun decision(id: String): ReviewDecision? = decisions[id]

    /** Records only the first decision, so repeated gesture callbacks never overwrite it. */
    fun review(id: String, decision: ReviewDecision): Boolean {
        if (!validId(id) || decisions.containsKey(id)) return false
        apply(Change(id, null, decision))
        return true
    }

    /** Returns a queued item to the unreviewed pile, without touching the media. */
    fun removeFromQueue(id: String): Boolean {
        if (decisions[id] != ReviewDecision.QUEUE_DELETE) return false
        apply(Change(id, ReviewDecision.QUEUE_DELETE, null))
        return true
    }

    fun undo(): String? {
        if (history.isEmpty()) return null
        val change = history.removeAt(history.lastIndex)
        set(change.id, change.before)
        return change.id
    }

    fun queuedIds(): List<String> = decisions.entries.mapNotNull { (id, value) ->
        id.takeIf { value == ReviewDecision.QUEUE_DELETE }
    }

    /** Call only after OS-confirmed success, with exactly the IDs in that OS request. */
    fun confirmDeleted(ids: Collection<String>): Int {
        val removed = ids.asSequence().filter { decisions[it] == ReviewDecision.QUEUE_DELETE }.toSet()
        if (removed.isEmpty()) return 0
        for (id in removed) decisions.remove(id)
        history.removeAll { it.id in removed }
        return removed.size
    }

    fun snapshot(): String = buildString {
        append(FORMAT).append('\n')
        for ((id, value) in decisions) append("D\t").append(code(value)).append('\t').append(id).append('\n')
        for ((id, before, after) in history) {
            append("H\t").append(code(before)).append('\t').append(code(after)).append('\t').append(id).append('\n')
        }
    }

    private fun apply(change: Change) {
        set(change.id, change.after)
        if (history.size >= MAX_HISTORY) history.removeAt(0)
        history.add(change)
    }

    private fun set(id: String, value: ReviewDecision?) {
        if (value == null) decisions.remove(id) else decisions[id] = value
    }

    companion object {
        private const val FORMAT = "SWIPE_REVIEW_V1"
        private const val MAX_ID_CHARS = 512
        private const val MAX_HISTORY = 2000

        private fun validId(id: String): Boolean = id.length in 1..MAX_ID_CHARS &&
            id.isNotBlank() && id.none { it.code in 0..31 || it.code in 127..159 }

        private fun code(value: ReviewDecision?): String = when (value) {
            ReviewDecision.KEEP -> "K"
            ReviewDecision.QUEUE_DELETE -> "Q"
            null -> "-"
        }

        private fun decode(code: String): ReviewDecision? = when (code) {
            "K" -> ReviewDecision.KEEP
            "Q" -> ReviewDecision.QUEUE_DELETE
            else -> null
        }

        fun restore(value: String?): ReviewState {
            if (value == null) return ReviewState()
            val rows = value.lineSequence().iterator()
            if (!rows.hasNext() || rows.next() != FORMAT) return ReviewState()
            val decisions = linkedMapOf<String, ReviewDecision>()
            val history = arrayListOf<Change>()
            val duplicates = hashSetOf<String>()
            var historyValid = true
            while (rows.hasNext()) {
                val row = rows.next()
                if (row.isEmpty()) continue
                if (row.length > MAX_ID_CHARS + 6) {
                    historyValid = false
                    continue
                }
                val fields = row.split('\t', limit = 5)
                when {
                    fields.size == 3 && fields[0] == "D" -> {
                        val id = fields[2]
                        val decision = decode(fields[1])
                        if (!validId(id) || decision == null) {
                            historyValid = false
                        } else if (id in duplicates || decisions.containsKey(id)) {
                            decisions.remove(id)
                            duplicates.add(id)
                            historyValid = false
                        } else {
                            decisions[id] = decision
                        }
                    }
                    fields.size == 4 && fields[0] == "H" -> {
                        val id = fields[3]
                        val before = decode(fields[1])
                        val after = decode(fields[2])
                        val transition = (fields[1] == "-" && after != null) ||
                            (before == ReviewDecision.QUEUE_DELETE && fields[2] == "-")
                        if (!validId(id) || !transition || history.size >= MAX_HISTORY) historyValid = false
                        else history.add(Change(id, before, after))
                    }
                    else -> historyValid = false
                }
            }
            if (historyValid) {
                val reversed = hashMapOf<String, ReviewDecision?>()
                for (change in history.asReversed()) {
                    val current = if (reversed.containsKey(change.id)) reversed[change.id] else decisions[change.id]
                    if (current != change.after) {
                        historyValid = false
                        break
                    }
                    reversed[change.id] = change.before
                }
            }
            return ReviewState(decisions, if (historyValid) history else arrayListOf())
        }
    }
}
