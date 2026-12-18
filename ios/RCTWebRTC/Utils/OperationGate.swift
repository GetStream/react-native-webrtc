//
// Copyright © 2026 Stream.io Inc. All rights reserved.
//

import Foundation

/// Lets operations run until ``invalidate()`` is called. ``invalidate()`` then rejects new
/// operations and waits for the admitted ones to finish.
///
/// Use it when one thread releases a resource while other threads may still be inside calls to it:
/// run every call through ``run(_:)`` and call ``invalidate()`` before releasing the resource. Once
/// ``invalidate()`` returns, no call is running and none will start.
///
/// No lock is held while an operation runs, so operations from different threads don't serialize on
/// each other, and an operation may run a nested one on the same gate.
final class OperationGate {

    private let condition = NSCondition()
    /// Number of admitted operations still running. Guarded by `condition`.
    private var inFlight = 0
    /// Set once by ``invalidate()``, never cleared. Guarded by `condition`.
    private var invalidated = false
    /// Used in the log when ``invalidate()`` has to wait.
    private let name: String

    init(name: String) {
        self.name = name
    }

    /// Runs `body`, or returns nil without running it once the gate is invalidated.
    @discardableResult
    func run<T>(_ body: () throws -> T) rethrows -> T? {
        guard enter() else {
            return nil
        }
        defer { leave() }
        return try body()
    }

    /// Rejects new operations, then waits until the admitted ones return. Idempotent.
    ///
    /// There is no timeout: giving up would let the caller release the resource while an operation is
    /// still using it. Logs once if it has to wait. Must not be called from a thread the
    /// admitted operations wait on, nor from inside ``run(_:)`` on the same gate (deadlock).
    func invalidate() {
        condition.lock()
        invalidated = true
        if inFlight > 0 {
            NSLog("[OperationGate] %@: invalidate() waiting for %d operation(s)", name, inFlight)
        }
        while inFlight > 0 {
            condition.wait()
        }
        condition.unlock()
    }

    private func enter() -> Bool {
        condition.lock()
        defer { condition.unlock() }
        guard !invalidated else {
            return false
        }
        inFlight += 1
        return true
    }

    private func leave() {
        condition.lock()
        inFlight -= 1
        if inFlight == 0 {
            condition.broadcast()
        }
        condition.unlock()
    }
}
