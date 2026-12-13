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
            PrayerPhase(context: context) { phase in
                HStack(spacing: 14) {
                    PrayerMark(phase: phase)
                        .frame(width: 30, height: 30)
                        .foregroundStyle(.mint)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(context.state.name)
                            .font(.headline)
                        Text(context.state.detail)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    PrayerCountdown(date: context.state.date, phase: phase)
                        .font(.system(.title3, design: .rounded, weight: .semibold))
                        .frame(minWidth: 82, alignment: .trailing)
                }
                .padding(16)
            }
            .activityBackgroundTint(Color(red: 0.06, green: 0.12, blue: 0.16))
            .activitySystemActionForegroundColor(.white)
            .foregroundStyle(.white)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    PrayerPhase(context: context) { phase in
                        PrayerMark(phase: phase)
                            .frame(width: 24, height: 24)
                            .foregroundStyle(.mint)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    PrayerPhase(context: context) { phase in
                        PrayerCountdown(date: context.state.date, phase: phase)
                            .font(.system(.body, design: .rounded, weight: .semibold))
                            .frame(minWidth: 80, alignment: .trailing)
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(context.state.name)
                            .font(.headline)
                        Text(context.state.detail)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                PrayerPhase(context: context) { phase in
                    PrayerMark(phase: phase)
                        .frame(width: 17, height: 17)
                        .foregroundStyle(.mint)
                }
            } compactTrailing: {
                PrayerPhase(context: context) { phase in
                    PrayerCountdown(date: context.state.date, phase: phase, compact: true)
                        .font(.system(.caption, design: .rounded, weight: .semibold))
                        .frame(minWidth: 42, alignment: .trailing)
                }
            } minimal: {
                PrayerPhase(context: context) { phase in
                    PrayerMark(phase: phase)
                        .frame(width: 17, height: 17)
                        .foregroundStyle(.mint)
                }
            }
        }
    }
}

private extension PrayerAttributes.ContentState {
    var detail: String {
        [time, district].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

private enum Phase {
    case upcoming
    case finalHour
    case arrived
}

private struct PrayerPhase<Content: View>: View {
    let context: ActivityViewContext<PrayerAttributes>
    @ViewBuilder let content: (Phase) -> Content

    var body: some View {
        let date = context.state.date
        let now = Date()
        let updates = [date.addingTimeInterval(-3600), date].filter { $0 > now }
        TimelineView(.explicit([now] + updates)) { timeline in
            let now = max(Date(), timeline.date)
            let phase: Phase = context.isStale || now >= date
                ? .arrived
                : date.timeIntervalSince(now) <= 3600 ? .finalHour : .upcoming
            content(phase)
        }
    }
}

private struct PrayerCountdown: View {
    let date: Date
    let phase: Phase
    var compact = false

    var body: some View {
        let now = Date()
        if phase == .arrived || date <= now {
            Text(compact ? "Vakit" : "Vakit geldi")
        } else {
            Text(timerInterval: now...date, pauseTime: date, countsDown: true)
                .monospacedDigit()
                .multilineTextAlignment(.trailing)
        }
    }
}

private struct PrayerMark: View {
    let phase: Phase

    var body: some View {
        switch phase {
        case .upcoming:
            Image(systemName: "moon.fill")
                .resizable()
                .scaledToFit()
                .accessibilityHidden(true)
        case .finalHour, .arrived:
            MosqueMark()
                .accessibilityHidden(true)
        }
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
