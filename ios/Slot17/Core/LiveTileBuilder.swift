import Foundation

/// Turns what the app knows into the Live Activity's state, using the same meanings as the meters.
enum LiveTileBuilder {
    struct Input {
        var linkLost: Bool
        var detectorRunning: Bool
        var receiverQuiet: Bool
        var top: MeterRow?
        var lastAlert: AlertRecord?
        var lastMark: Sighting? = nil
        var settings: AlertSettings
        var style: DisplayStyle
        var demo: Bool
        var now: Date
        /// When the top channel's burst was heard, from the unrounded age (the meters round theirs).
        var topHeardAt: Date? = nil
        /// The Pi's id for that burst, when it sends one.
        var topBurstID: String? = nil
        /// What was shown last, so the same burst keeps the same time despite small clock jitter.
        var previous: LiveTileState? = nil
        /// The word about the car computer's software, while it is news.
        var software: LiveTileState.Software? = nil
        /// Channels heard in the last minute besides the top one.
        var othersActive: Int = 0
        /// How old the car's newest data is, in seconds.
        var carAge: Double? = nil
    }

    /// Car data older than this (but not yet lost) is called late on the tile; the car pushes at least
    /// every 2 s, so up to about 3 s is normal. Once late, it is called late until below `slowClears`.
    static let slowAfter: TimeInterval = 5
    static let slowClears: TimeInterval = 3.5
    /// The last channel heard is shown while listening for this long.
    static let lastHeardFor: TimeInterval = 30 * 60
    /// A mark names the channel heard within this long of the tap.
    static let markContextWithin: TimeInterval = 120

    /// A beep older than this is not shown on the tile any more.
    static let alertShownFor: TimeInterval = 15 * 60
    /// How long a marked sighting answers on the tile.
    static let markShownFor: TimeInterval = 30

    static func make(_ i: Input) -> LiveTileState {
        var state = LiveTileState.placeholder
        state.colours = [i.style.weak, i.style.silent, i.style.chime, i.style.strongOutline]
        state.badge = i.style.strongBadge
        state.demo = i.demo
        if let alert = i.lastAlert, let sound = alert.sound, sound == .urgent || sound == .chime,
           i.now.timeIntervalSince(alert.at) < alertShownFor {
            state.lastAlert = .init(urgent: sound == .urgent, channel: alert.channel,
                                    strength: alert.strength.map { Int($0.rounded()) }, at: alert.at)
        }
        if let mark = i.lastMark, i.now.timeIntervalSince(mark.seenAt) < markShownFor {
            state.mark = .init(title: mark.label.title, at: mark.seenAt)
        }
        // A beep in the last minute keeps its line: it matters more than news about software.
        if let software = i.software, i.lastAlert.map({ i.now.timeIntervalSince($0.at) >= 60 }) ?? true {
            state.software = software
        }
        if i.linkLost {
            state.phase = .linkLost
        } else if !i.detectorRunning {
            state.phase = .stopped
        } else if i.receiverQuiet {
            state.phase = .receiverQuiet
        } else if let top = i.top {
            state.phase = .signal
            state.channel = top.ch
            state.strength = top.strength.map { Int($0.rounded()) }
            state.level = Meters.level(top.strength, urgent: i.settings.urgentLevel)
            state.frequent = top.frequent
            // Whole seconds. The same burst keeps the time already shown, so clock jitter never causes
            // an update; a new burst always gets its own time. The Pi's burst id decides which is which;
            // without one, within 1.5 s on the same channel counts as the same burst.
            let exact = i.topHeardAt ?? i.now.addingTimeInterval(-top.age)
            let rounded = Date(timeIntervalSince1970: exact.timeIntervalSince1970.rounded())
            state.burstID = i.topBurstID
            var sameBurst = false
            if let previous = i.previous, previous.channel == top.ch, let shown = previous.heardAt {
                if let old = previous.burstID, let new = i.topBurstID {
                    sameBurst = old == new
                } else {
                    sameBurst = abs(shown.timeIntervalSince(rounded)) < 1.5
                }
                if sameBurst { state.heardAt = shown }
            }
            if !sameBurst { state.heardAt = rounded }
            if Meters.isStrong(top.strength, i.settings) {
                state.tone = .strong
            } else {
                switch Meters.colour(top.strength, i.settings) {
                case .red: state.tone = .chime
                case .yellow: state.tone = .silent
                case .weak: state.tone = .weak
                case .grey: state.tone = .none
                }
            }
            if let alert = i.lastAlert, alert.sound == .urgent || alert.sound == .chime, alert.channel == top.ch {
                let since = i.now.timeIntervalSince(alert.at)
                let itsBurst = alert.at.addingTimeInterval(-alert.age)
                if (since >= 0 && since < Meters.beepHold) || i.topBurstID == alert.id
                    || abs(exact.timeIntervalSince(itsBurst)) < 0.5 {
                    state.beeped = true
                }
            }
            state.call = top.call ? true : nil
            state.rising = top.rising ? true : nil
            state.others = i.othersActive > 0 ? i.othersActive : nil
            if top.standby {
                // An idle radio makes no sound: never the red of a beep or STRONG, and its own colour on the tile.
                state.standby = true
                state.radios = top.radios > 1 ? top.radios : nil
                if state.tone.rank > LiveTileState.Tone.silent.rank { state.tone = .silent }
                state.rising = top.trend == "rising" ? true : nil
            }
        } else {
            state.phase = .listening
            if let previous = i.previous {
                if previous.phase == .signal, let channel = previous.channel, let at = previous.heardAt {
                    state.lastHeard = .init(channel: channel, at: at)
                } else {
                    state.lastHeard = previous.lastHeard
                }
            }
            if let last = state.lastHeard, i.now.timeIntervalSince(last.at) > lastHeardFor { state.lastHeard = nil }
        }
        if state.phase == .signal || state.phase == .listening, let age = i.carAge,
           age > (i.previous?.slow == true ? slowClears : slowAfter) {
            state.slow = true
        }
        if var mark = state.mark {
            if let old = i.previous?.mark, old.title == mark.title, old.at == mark.at {
                mark.context = old.context
            } else {
                mark.context = markContext(mark.at, state)
            }
            state.mark = mark
        }
        return state
    }

    /// "L60 12 s before": the channel heard nearest a tap, if any within two minutes.
    static func markContext(_ at: Date, _ state: LiveTileState) -> String? {
        var heard: LiveTileState.Heard?
        if state.phase == .signal, let channel = state.channel, let time = state.heardAt {
            heard = .init(channel: channel, at: time)
        } else {
            heard = state.lastHeard
        }
        guard let heard else { return nil }
        let gap = at.timeIntervalSince(heard.at)
        guard abs(gap) <= markContextWithin else { return nil }
        let seconds = Int(abs(gap).rounded())
        return "L\(heard.channel) \(seconds) s \(gap >= 0 ? "before" : "after")"
    }
}

/// What the tile says about the car computer's software, and for how long once it appears.
enum SoftwareNote {
    static func make(_ update: UpdateState?) -> (software: LiveTileState.Software, shownFor: TimeInterval)? {
        guard let update else { return nil }
        let commit = String((update.commit ?? "").prefix(7))
        switch update.state {
        case "installed":
            return (.init(text: commit.isEmpty ? "Software updated" : "Updated to \(commit)", problem: false), 300)
        case "staged":
            return (.init(text: "Update ready for next start", problem: false), 120)
        case "rejected":
            return (.init(text: "Update failed its checks", problem: true), 300)
        case "error":
            return (.init(text: "Update problem", problem: true), 300)
        default:
            return nil
        }
    }
}

/// When the tile first showed a software state, kept across launches (app 1.10.1). The car computer reports an
/// update as installed for its whole power-up, and an app that iOS ended and started again showed "Updated to …"
/// for another five minutes each time (the operator, on CarPlay, 5 December 2026).
struct SoftwareNoteSeen {
    static let key = "slot17.softwareNoteSeen"
    var store: UserDefaults = .standard

    /// How long ago `state` was first shown, remembering it if it is new. Never negative: a clock set back shows
    /// it again for its few minutes at most.
    func shownAgo(_ state: String, now: Date) -> TimeInterval {
        if let saved = store.dictionary(forKey: Self.key), saved["state"] as? String == state,
           let at = saved["at"] as? Double {
            return max(0, now.timeIntervalSince1970 - at)
        }
        store.set(["state": state, "at": now.timeIntervalSince1970], forKey: Self.key)
        return 0
    }
}

/// When to send an update: at once for what matters, otherwise sparingly. The tile's clocks count
/// up on the device by themselves, so time passing never needs an update.
///
/// Sparingly, because iOS stops keeping up: on every long drive from 24 November to 15 December 2026 it reported
/// every update back until about 240, 20 to 36 minutes in, and then about 4 a minute, so beeps reached the tile late.
/// Apple documents no such limit for updates made by the app itself.
struct LiveTilePolicy {
    /// Ordinary changes (another dB, a quieter colour) at most this often. 20 s since 1.11.0: with a channel new to
    /// the tile sent at once, the drive of 19 December 2026 replayed to 200 updates an hour against 201 before.
    static let ordinaryGap: TimeInterval = 20
    /// A channel not on the tile for this long is new: sent at once, not after the ordinary gap.
    static let newChannelAfter: TimeInterval = 60
    /// A weak idle radio on the tile changes it at most this often, and is never sent at once: iOS counts updates and
    /// a beep must not wait for them. Eight drives of December 2026 replayed to 150 updates an hour, 152 without weak
    /// ones and 199 without this rule (1.13.0).
    static let weakStandbyGap: TimeInterval = 60
    /// Smaller changes than these are not worth an update of their own: they go with the next one.
    static let readableDB = 3
    static let readableClock: TimeInterval = 15
    /// The server's `tile_gap_s` can make this longer, never shorter than `ordinaryGap`.
    var minInterval: TimeInterval = ordinaryGap {
        didSet { if minInterval < Self.ordinaryGap { minInterval = Self.ordinaryGap } }
    }
    /// A periodic update just to move the stale date on, so the tile can say "not updating" honestly.
    static let keepAlive: TimeInterval = 60
    /// The tile shows "Not updating" if nothing arrives for this long: two missed keep-alives.
    static let staleAfter: TimeInterval = 130

    private(set) var sent: LiveTileState?
    private(set) var sentAt: TimeInterval = -.infinity
    /// When each channel was last on the tile.
    private(set) var shownAt: [Int: TimeInterval] = [:]

    /// Changes that may not wait: a new beep, a problem or its end, a step up to red or STRONG, a new sighting,
    /// news about the software, car data turning late, the first signal after listening. The rest can: quieter
    /// colours, calls, signal going. A channel new to the tile also goes at once (`isNewChannel`).
    static func isUrgent(_ old: LiveTileState?, _ new: LiveTileState) -> Bool {
        guard let old else { return true }
        return isProblem(old.phase) != isProblem(new.phase) || (isProblem(new.phase) && old.phase != new.phase)
            || ((old.phase != .signal || old.weakStandby) && new.phase == .signal && !new.weakStandby)
            || (new.lastAlert != nil && old.lastAlert != new.lastAlert) || old.demo != new.demo || old.lang != new.lang
            // A beep taken back because it was not heard (24 December 2026: "Urgent L119" stood on the tile for a
            // beep that never sounded). One that merely grew too old can wait.
            || (new.lastAlert == nil && (old.lastAlert.map { (0..<60).contains(Date().timeIntervalSince($0.at)) } ?? false))
            || (new.mark != nil && old.mark != new.mark)
            || (new.software != nil && old.software != new.software)
            || (new.phase == .signal && new.tone.rank >= LiveTileState.Tone.chime.rank && new.tone.rank > old.tone.rank)
            || (new.slow == true && old.slow != true)
    }

    private static func isProblem(_ phase: LiveTileState.Phase) -> Bool { phase != .signal && phase != .listening }

    /// A channel at the top that the tile has not shown for a minute: the user on CarPlay saw a new radio up to
    /// 15 s late (20 December 2026). Replayed on 19 December: at once instead of a median 2.8 s and up to 10.8 s.
    func isNewChannel(_ new: LiveTileState, now: TimeInterval) -> Bool {
        guard new.phase == .signal, !new.weakStandby, let channel = new.channel else { return false }
        if sent?.phase == .signal && sent?.channel == channel { return false }
        return now - (shownAt[channel] ?? -.infinity) > Self.newChannelAfter
    }

    /// A change a driver can read: not a dB or two, and not a newer burst on the same channel while the shown one
    /// is under 15 s old. Those go with the next update or the keep-alive.
    static func isReadableChange(_ old: LiveTileState?, _ new: LiveTileState) -> Bool {
        guard let old else { return true }
        var was = old, now = new
        was.rev = nil
        now.rev = nil
        if was.phase == .signal, now.phase == .signal, was.channel == now.channel, was.tone == now.tone {
            if let a = was.strength, let b = now.strength, abs(a - b) < readableDB {
                now.strength = was.strength
                now.level = was.level
            }
            if let a = was.heardAt, let b = now.heardAt, b >= a, b.timeIntervalSince(a) < readableClock {
                now.heardAt = was.heardAt
                now.burstID = was.burstID
            }
        }
        return was != now
    }

    func shouldSend(_ new: LiveTileState, now: TimeInterval) -> Bool {
        if Self.isUrgent(sent, new) || isNewChannel(new, now: now) { return true }
        if Self.isReadableChange(sent, new) {
            let weak = new.weakStandby || sent?.weakStandby == true
            return now - sentAt >= (weak ? max(minInterval, Self.weakStandbyGap) : minInterval)
        }
        return now - sentAt >= Self.keepAlive
    }

    mutating func didSend(_ state: LiveTileState, now: TimeInterval) {
        // The channel shown until now was on the tile until now.
        if let old = sent, old.phase == .signal, let channel = old.channel { shownAt[channel] = now }
        if state.phase == .signal, let channel = state.channel { shownAt[channel] = now }
        shownAt = shownAt.filter { now - $0.value <= Self.newChannelAfter }
        sent = state
        sentAt = now
    }

    mutating func reset() {
        sent = nil
        sentAt = -.infinity
        shownAt = [:]
    }
}

extension LiveTileState {
    /// Shows only a weak idle radio (`MeterRow.weakStandby`).
    var weakStandby: Bool { phase == .signal && standby == true && Double(strength ?? 0) < Meters.standbyStrongDB }
}

extension LiveTileState.Tone {
    /// Louder colours rank higher; a step up to red or STRONG is sent at once.
    var rank: Int {
        switch self {
        case .none: return 0
        case .weak: return 1
        case .silent: return 2
        case .chime: return 3
        case .strong: return 4
        }
    }
}
