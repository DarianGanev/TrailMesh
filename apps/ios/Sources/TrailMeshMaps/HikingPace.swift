public struct HikingPace {
    private struct Fix {
        let time: Double
        let kmLeft: Double
        let secondsLeft: Double
    }

    private var start: Fix?
    private var previous: Fix?
    private var nearestKm = 0.0

    public init() {}

    public mutating func estimate(time: Double, kmLeft: Double, secondsLeft: Double) -> Double {
        let fix = Fix(time: time, kmLeft: kmLeft, secondsLeft: secondsLeft)
        let gap = time - (previous?.time ?? time)
        // Do not learn from a clock change, a long gap, a map snap or backtracking.
        guard let first = start, let last = previous, (0...600).contains(gap),
              abs(last.kmLeft - kmLeft) <= 0.1 + 0.005 * gap, kmLeft <= nearestKm + 0.1 else {
            start = fix
            previous = fix
            nearestKm = kmLeft
            return secondsLeft
        }
        previous = fix
        nearestKm = min(nearestKm, kmLeft)
        let expected = first.secondsLeft - secondsLeft
        guard first.kmLeft - kmLeft >= 0.5, expected >= 600 else { return secondsLeft }

        // Fade the fast-start allowance between halfway and the final quarter.
        let remaining = kmLeft / first.kmLeft
        let allowance = 0.2 * remaining * min(1.0, max(0.0, 4 * remaining - 1))
        let pace = (time - first.time) / expected
        let adjustment = min(0.3, max(-0.3, pace - 1 + allowance))
        return secondsLeft * (1 + adjustment / 2)
    }
}
