#if os(iOS)
import ActivityKit
import Foundation

@available(iOS 16.2, *)
struct PrayerAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        let date: Date
        let name: String
        let time: String
        let district: String?
    }
}
#endif
