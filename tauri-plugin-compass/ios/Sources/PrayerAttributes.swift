#if os(iOS)
import ActivityKit
import Foundation

@available(iOS 16.2, *)
struct PrayerAttributes: ActivityAttributes {
    struct Following: Codable, Hashable {
        let date: Date
        let name: String
        let time: String
    }

    struct ContentState: Codable, Hashable {
        let date: Date
        let name: String
        let time: String
        let district: String?
        var following: [Following]?

        func display(at now: Date, stale: Bool) -> Self {
            guard stale || date <= now, let following, !following.isEmpty else { return self }
            let prayer = following.first { $0.date > now } ?? following[following.count - 1]
            return Self(date: prayer.date, name: prayer.name, time: prayer.time, district: district)
        }
    }
}
#endif
