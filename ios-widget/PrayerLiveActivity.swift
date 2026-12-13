import ActivityKit
import SwiftUI
import WidgetKit

@main
struct PrayerWidgets: WidgetBundle {
    var body: some Widget {
        PrayerLiveActivity()
    }
}

struct PrayerLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: PrayerAttributes.self) { context in
            let prayer = context.state.display(at: Date(), stale: context.isStale)
            HStack(spacing: 14) {
                PrayerMark(date: prayer.date)
                    .frame(width: 30, height: 30)
                    .foregroundStyle(.mint)
                VStack(alignment: .leading, spacing: 3) {
                    Text(prayer.name).font(.headline)
                    Text(prayer.detail).font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                PrayerCountdown(date: prayer.date)
                    .font(.system(.title3, design: .rounded, weight: .semibold))
                    .frame(width: 100, alignment: .trailing)
            }
            .padding(16)
            .activityBackgroundTint(Color(red: 0.06, green: 0.12, blue: 0.16))
            .activitySystemActionForegroundColor(.white)
            .foregroundStyle(.white)
        } dynamicIsland: { context in
            let prayer = context.state.display(at: Date(), stale: context.isStale)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    PrayerMark(date: prayer.date)
                        .frame(width: 24, height: 24)
                        .foregroundStyle(.mint)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    PrayerCountdown(date: prayer.date)
                        .font(.system(.body, design: .rounded, weight: .semibold))
                        .frame(width: 92, alignment: .trailing)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(prayer.name).font(.headline)
                        Text(prayer.detail).font(.caption).foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                PrayerMark(date: prayer.date)
                    .frame(width: 17, height: 17)
                    .foregroundStyle(.mint)
            } compactTrailing: {
                EmptyView()
            } minimal: {
                PrayerMark(date: prayer.date)
                    .frame(width: 17, height: 17)
                    .foregroundStyle(.mint)
            }
        }
    }
}

private extension PrayerAttributes.ContentState {
    var detail: String {
        [time, district].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

private struct PrayerCountdown: View {
    let date: Date

    var body: some View {
        let now = Date()
        if date <= now {
            Text("Vakit geldi")
        } else {
            Text(timerInterval: now...date, countsDown: true)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .multilineTextAlignment(.trailing)
        }
    }
}

private struct PrayerMark: View {
    let date: Date

    var body: some View {
        let now = Date()
        let finalHour = date.addingTimeInterval(-3600)
        TimelineView(.explicit(finalHour > now ? [now, finalHour] : [now])) { timeline in
            if timeline.date < finalHour {
                Image(systemName: "moon.fill").resizable().scaledToFit()
            } else {
                MosqueMark()
            }
        }
        .accessibilityHidden(true)
    }
}

private struct MosqueMark: Shape {
    func path(in rect: CGRect) -> Path {
        let size = min(rect.width, rect.height)
        let origin = CGPoint(x: rect.midX - size / 2, y: rect.midY - size / 2)
        func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: origin.x + x * size, y: origin.y + y * size)
        }
        var path = Path()
        path.move(to: point(0.24, 0.88))
        path.addLine(to: point(0.24, 0.60))
        path.addQuadCurve(to: point(0.57, 0.29), control: point(0.27, 0.46))
        path.addQuadCurve(to: point(0.90, 0.60), control: point(0.87, 0.46))
        path.addLine(to: point(0.90, 0.88))
        path.closeSubpath()
        path.move(to: point(0.07, 0.88))
        path.addLine(to: point(0.07, 0.32))
        path.addLine(to: point(0.13, 0.19))
        path.addLine(to: point(0.19, 0.32))
        path.addLine(to: point(0.19, 0.88))
        path.closeSubpath()
        return path
    }
}
