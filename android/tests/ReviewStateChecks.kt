package org.example.swipe

fun main() {
    val state = ReviewState()
    check(state.undo() == null)
    check(!state.review("\n", ReviewDecision.KEEP))
    check(!state.review("media\t1", ReviewDecision.KEEP))
    check(!state.review("x".repeat(513), ReviewDecision.KEEP))
    val sample = "content://media/external/images/media/1"
    val kept = "content://media/external/images/media/2"
    val other = "content://media/external/video/media/3"
    check(state.review(sample, ReviewDecision.QUEUE_DELETE))
    check(!state.review(sample, ReviewDecision.KEEP))
    check(state.review(kept, ReviewDecision.KEEP))
    check(state.review(other, ReviewDecision.QUEUE_DELETE))
    check(state.queuedIds() == listOf(sample, other))
    check(state.decisionCount == 3 && state.undoDepth == 3)

    val beforeOsRequest = state.snapshot()
    // Cancel/failure deliberately does not invoke confirmDeleted; off-device is not a deletion signal.
    val reopened = ReviewState.restore(beforeOsRequest)
    check(reopened.queuedIds() == listOf(sample, other))
    check(reopened.decision(kept) == ReviewDecision.KEEP)
    check(reopened.snapshot() == beforeOsRequest)
    check(reopened.removeFromQueue(sample))
    check(!reopened.removeFromQueue(sample))
    check(reopened.decision(sample) == null)
    val reopenedAgain = ReviewState.restore(reopened.snapshot())
    check(reopenedAgain.undo() == sample)
    check(reopenedAgain.decision(sample) == ReviewDecision.QUEUE_DELETE)
    check(reopenedAgain.undo() == other && reopenedAgain.decision(other) == null)
    check(reopenedAgain.undo() == kept && reopenedAgain.decision(kept) == null)

    val osSucceeded = ReviewState.restore(beforeOsRequest)
    check(osSucceeded.confirmDeleted(listOf(other, other, "not requested", kept)) == 1)
    check(osSucceeded.queuedIds() == listOf(sample))
    check(osSucceeded.decision(kept) == ReviewDecision.KEEP)
    check(osSucceeded.undo() == kept)
    check(osSucceeded.undo() == sample)
    check(osSucceeded.undo() == null && osSucceeded.decision(other) == null)

    val malformed = ReviewState.restore(beforeOsRequest + "H\t-\tQ\tphantom\n")
    check(malformed.queuedIds() == listOf(sample, other) && malformed.undo() == null)
    check(ReviewState.restore("newer-format\nD\tQ\t$sample\n").queuedIds().isEmpty())
    check(ReviewState.restore(beforeOsRequest + "D\tK\t$sample\n").queuedIds() == listOf(other))
    val longHistory = ReviewState()
    repeat(2100) { check(longHistory.review("item-$it", ReviewDecision.KEEP)) }
    val recent = ReviewState.restore(longHistory.snapshot())
    check(recent.decisionCount == 2100 && recent.undoDepth == 2000)
    check(recent.undo() == "item-2099" && recent.decision("item-0") == ReviewDecision.KEEP)
    println("ReviewState: all standalone Kotlin checks passed")
}
