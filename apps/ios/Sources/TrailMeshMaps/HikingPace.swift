import Foundation

public struct HikingPace {
    private struct Fix {
        let time: Double
        let kmLeft: Double
        let secondsLeft: Double
    }

    private var start: Fix?
    private var previous: Fix?
    private var recentElapsed = 0.0
    private var recentExpected = 0.0
    private var nearestKm = 0.0

    public init() {}

    public mutating func estimate(time: Double, kmLeft: Double, secondsLeft: Double) -> Double {
        let fix = Fix(time: time, kmLeft: kmLeft, secondsLeft: secondsLeft)
        let gap = time - (previous?.time ?? time)
        // Do not learn from a clock change, a long gap, a map snap or backtracking.
        guard let first = start, let last = previous, (0...600).contains(gap),
              abs(last.kmLeft - kmLeft) <= 0.1 + 0.005 * gap, kmLeft <= nearestKm + 0.1 else {
            recentElapsed = 0.0
            recentExpected = 0.0
            start = fix
            previous = fix
            nearestKm = kmLeft
            return secondsLeft
        }
        // Decay in terrain time so a change in GPS sampling rate doesn't change the pace.
        let progress = max(0, last.secondsLeft - secondsLeft)
        let window = 240.0
        let faded = -expm1(-progress / window)
        let weight = progress > 0 ? window * faded / progress : 1
        recentElapsed = recentElapsed * (1 - faded) + gap * weight
        recentExpected = recentExpected * (1 - faded) + progress * weight
        previous = fix
        nearestKm = min(nearestKm, kmLeft)
        let expected = first.secondsLeft - secondsLeft
        guard first.kmLeft - kmLeft >= 0.5, expected >= 600 else { return secondsLeft }

        let remaining = kmLeft / first.kmLeft
        let pace = (time - first.time) / expected
        let overall = min(0.3, max(-0.3, pace - 1 + 0.2 * remaining))
        let recent = min(0.3, max(-0.3, recentElapsed / recentExpected - 1))

        // From halfway to the last quarter, shift up to 75% of the correction to recent pace.
        let blend = min(0.75, max(0, (0.5 - remaining) * 3))
        let adjustment = overall + blend * (recent - overall)
        return secondsLeft * (1 + adjustment / 2)
    }
}
