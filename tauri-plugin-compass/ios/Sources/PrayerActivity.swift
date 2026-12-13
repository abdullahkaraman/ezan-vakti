import Foundation

#if os(iOS)
import ActivityKit
import UIKit

@MainActor
enum PrayerActivity {
    private struct ScheduledPrayer: Decodable {
        let at: Double
        let name: String
        let time: String
        let district: String?
    }

    private static var pendingSync: Task<Void, Never>?
    private static var expiration: Task<Void, Never>?

    static func sync(
        schedule: String,
        enabled: Bool,
        userInitiated: Bool,
        completion: @escaping (String?) -> Void
    ) {
        guard #available(iOS 16.2, *) else {
            completion(enabled && userInitiated ? "Canlı Etkinlikler için iOS 16.2 veya üzeri gerekir." : nil)
            return
        }

        let previousSync = pendingSync
        pendingSync = Task {
            await previousSync?.value
            do {
                try await apply(schedule: schedule, enabled: enabled, userInitiated: userInitiated)
                completion(nil)
            } catch {
                completion(error.localizedDescription)
            }
        }
    }

    @available(iOS 16.2, *)
    private static func apply(schedule: String, enabled: Bool, userInitiated: Bool) async throws {
        let activities = Activity<PrayerAttributes>.activities
        guard enabled, ActivityAuthorizationInfo().areActivitiesEnabled else {
            expiration?.cancel()
            for activity in activities {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
            if enabled && userInitiated {
                throw NSError(domain: "PrayerActivity", code: 1, userInfo: [
                    NSLocalizedDescriptionKey: "Canlı Etkinliklere Ayarlar’dan izin verin."
                ])
            }
            return
        }

        let schedule = try JSONDecoder().decode([ScheduledPrayer].self, from: Data(schedule.utf8))
        expiration?.cancel()
        let now = Date()
        let upcoming = schedule
            .map { prayer in
                PrayerAttributes.ContentState(
                    date: Date(timeIntervalSince1970: prayer.at / 1000),
                    name: prayer.name,
                    time: prayer.time,
                    district: prayer.district
                )
            }
            .filter { $0.date > now }
            .sorted { $0.date < $1.date }

        var next = upcoming.first
        // Supply the widget with the next targets for a stale-date redraw while suspended.
        next?.following = upcoming.dropFirst().prefix(6).map {
            PrayerAttributes.Following(date: $0.date, name: $0.name, time: $0.time)
        }

        let active = activities.first { $0.content.state.date == next?.date }
        for activity in activities where activity.id != active?.id {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
        guard let next, next.date > Date() else { return }

        let content = ActivityContent(state: next, staleDate: next.date)
        if let active {
            if active.content.state != next {
                await active.update(content)
            }
            expire(active, at: next.date)
        } else if UIApplication.shared.applicationState == .active {
            let activity = try Activity.request(attributes: PrayerAttributes(), content: content)
            expire(activity, at: next.date)
        }
    }

    @available(iOS 16.2, *)
    private static func expire(_ activity: Activity<PrayerAttributes>, at date: Date) {
        expiration = Task {
            do {
                try await Task.sleep(for: .seconds(max(0, date.timeIntervalSinceNow)))
            } catch {
                return
            }
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }
}
#endif
