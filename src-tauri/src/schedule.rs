//! Pure prayer-time logic: no I/O, and `now` is always a parameter.

use chrono::{DateTime, Duration, LocalResult, NaiveDate, NaiveDateTime, NaiveTime, TimeZone, Utc};
use chrono_tz::Tz;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub enum Prayer {
    Imsak,
    Gunes,
    Ogle,
    Ikindi,
    Aksam,
    Yatsi,
}

impl Prayer {
    pub const ALL: [Prayer; 6] = [
        Prayer::Imsak,
        Prayer::Gunes,
        Prayer::Ogle,
        Prayer::Ikindi,
        Prayer::Aksam,
        Prayer::Yatsi,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Prayer::Imsak => "İmsak",
            Prayer::Gunes => "Güneş",
            Prayer::Ogle => "Öğle",
            Prayer::Ikindi => "İkindi",
            Prayer::Aksam => "Akşam",
            Prayer::Yatsi => "Yatsı",
        }
    }

    /// The name with its dative suffix, as used in "İkindi'ye 43 dk".
    pub fn dative(self) -> &'static str {
        match self {
            Prayer::Imsak => "İmsak'a",
            Prayer::Gunes => "Güneş'e",
            Prayer::Ogle => "Öğle'ye",
            Prayer::Ikindi => "İkindi'ye",
            Prayer::Aksam => "Akşam'a",
            Prayer::Yatsi => "Yatsı'ya",
        }
    }
}

/// A prayer period. Güneş is not one: it is the moment Sabah leaves, and no
/// period is active from then until Öğle.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
pub enum Vakit {
    Sabah,
    Ogle,
    Ikindi,
    Aksam,
    Yatsi,
}

impl Vakit {
    pub const ALL: [Vakit; 5] = [
        Vakit::Sabah,
        Vakit::Ogle,
        Vakit::Ikindi,
        Vakit::Aksam,
        Vakit::Yatsi,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Vakit::Sabah => "Sabah",
            Vakit::Ogle => "Öğle",
            Vakit::Ikindi => "İkindi",
            Vakit::Aksam => "Akşam",
            Vakit::Yatsi => "Yatsı",
        }
    }

    /// Stable lowercase ASCII name for stored data.
    pub fn key(self) -> &'static str {
        match self {
            Vakit::Sabah => "sabah",
            Vakit::Ogle => "ogle",
            Vakit::Ikindi => "ikindi",
            Vakit::Aksam => "aksam",
            Vakit::Yatsi => "yatsi",
        }
    }

    pub fn start(self) -> Prayer {
        match self {
            Vakit::Sabah => Prayer::Imsak,
            Vakit::Ogle => Prayer::Ogle,
            Vakit::Ikindi => Prayer::Ikindi,
            Vakit::Aksam => Prayer::Aksam,
            Vakit::Yatsi => Prayer::Yatsi,
        }
    }

    /// The boundary at which this period goes out.
    pub fn end(self) -> Prayer {
        match self {
            Vakit::Sabah => Prayer::Gunes,
            Vakit::Ogle => Prayer::Ikindi,
            Vakit::Ikindi => Prayer::Aksam,
            Vakit::Aksam => Prayer::Yatsi,
            Vakit::Yatsi => Prayer::Imsak,
        }
    }
}

/// Minutes before the end of each period; a missing period has no reminder.
pub type Reminders = BTreeMap<Vakit, u32>;

pub const MAX_REMINDER_MINUTES: u32 = 120;

/// What the user chose for reminders: how to tell them, how early, and for
/// which periods. Everything is off until they turn it on.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct ReminderSettings {
    /// Send a passive notification.
    pub notify: bool,
    /// Open the "did you pray?" window.
    pub ask: bool,
    pub minutes: u32,
    pub vakits: BTreeSet<Vakit>,
}

impl Default for ReminderSettings {
    fn default() -> Self {
        Self {
            notify: false,
            ask: false,
            minutes: 20,
            vakits: BTreeSet::new(),
        }
    }
}

impl ReminderSettings {
    /// Files up to v0.2.x kept minutes per period and always opened the
    /// question window. The most common value wins; ties go to the smaller.
    pub fn from_legacy(legacy: &Reminders) -> Self {
        let mut counts: BTreeMap<u32, usize> = BTreeMap::new();
        for &minutes in legacy.values() {
            *counts.entry(minutes).or_default() += 1;
        }
        let Some(minutes) = counts
            .iter()
            .max_by_key(|&(&minutes, &count)| (count, std::cmp::Reverse(minutes)))
            .map(|(&minutes, _)| minutes)
        else {
            return Self::default();
        };
        Self {
            notify: false,
            ask: true,
            minutes,
            vakits: legacy.keys().copied().collect(),
        }
    }

    pub fn validate(&self) -> Result<(), &'static str> {
        if (1..=MAX_REMINDER_MINUTES).contains(&self.minutes) {
            Ok(())
        } else {
            Err("Geçersiz dakika değeri.")
        }
    }

    /// The per-period schedule `due_reminders` works from; empty when neither
    /// way of telling the user is on.
    pub fn schedule(&self) -> Reminders {
        if !(self.notify || self.ask) {
            return Reminders::new();
        }
        self.vakits.iter().map(|&v| (v, self.minutes)).collect()
    }

    /// Whether the passive notification goes out for a due reminder. The
    /// question window stands in for it only when it could not open and
    /// notifications are off, so nobody is told twice.
    pub fn should_notify(&self, question_failed: bool) -> bool {
        self.notify || (self.ask && question_failed)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Due {
    pub vakit: Vakit,
    pub minutes_left: i64,
}

impl Due {
    pub fn message(&self) -> String {
        format!(
            "{} vaktinin çıkmasına {} dakika kaldı",
            self.vakit.name(),
            self.minutes_left
        )
    }

    pub fn question(&self) -> String {
        format!(
            "{} vaktinin çıkmasına {} dakika var. Namazı kıldın mı?",
            self.vakit.name(),
            self.minutes_left
        )
    }
}

/// Reminders whose moment fell in `(after, now]` and whose period is still in.
///
/// A Mac asleep through the moment catches up on wake, reporting the time really
/// left; if the period ended meanwhile a late reminder would be false, so it is
/// dropped. Because `after` starts at launch, restarting cannot repeat one.
pub fn due_reminders(
    list: &[Boundary],
    reminders: &Reminders,
    after: DateTime<Utc>,
    now: DateTime<Utc>,
) -> Vec<Due> {
    let mut due = Vec::new();
    for (&vakit, &minutes) in reminders {
        for boundary in list.iter().filter(|b| b.prayer == vakit.end()) {
            let moment = boundary.at - Duration::minutes(i64::from(minutes));
            if after < moment && moment <= now && now < boundary.at {
                let left = (boundary.at - now).num_seconds();
                due.push(Due {
                    vakit,
                    minutes_left: (left + 59) / 60,
                });
            }
        }
    }
    due
}

/// The day the period began on, in the location's zone: a Yatsı that runs past
/// midnight still belongs to the evening it started.
pub fn prayer_day(
    list: &[Boundary],
    tz: Tz,
    vakit: Vakit,
    now: DateTime<Utc>,
) -> Option<NaiveDate> {
    list.iter()
        .filter(|b| b.prayer == vakit.start() && b.at <= now)
        .map(|b| b.at)
        .max()
        .map(|at| at.with_timezone(&tz).date_naive())
}

/// One day's published wall-clock times, in `Prayer::ALL` order.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct DayTimes {
    pub date: NaiveDate,
    pub times: [NaiveTime; 6],
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Boundary {
    pub day: NaiveDate,
    pub prayer: Prayer,
    pub at: DateTime<Utc>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Status {
    /// `None` only when `now` precedes the first known boundary.
    pub current: Option<Prayer>,
    pub next: Boundary,
    pub remaining_secs: i64,
}

fn resolve(tz: Tz, local: NaiveDateTime) -> DateTime<Utc> {
    match tz.from_local_datetime(&local) {
        LocalResult::Single(at) => at.with_timezone(&Utc),
        // Autumn DST overlap: the first occurrence is the one that comes up next.
        LocalResult::Ambiguous(first, _) => first.with_timezone(&Utc),
        // Spring DST gap: this wall-clock time does not exist, so step past it.
        LocalResult::None => resolve(tz, local + Duration::hours(1)),
    }
}

/// Flattens the days into one instant-ordered list.
///
/// At high latitudes a published time can fall after midnight of the following
/// day (Yatsı at 00:30), which shows up as a time earlier than its predecessor.
pub fn boundaries(days: &[DayTimes], tz: Tz) -> Vec<Boundary> {
    let mut sorted: Vec<&DayTimes> = days.iter().collect();
    sorted.sort_by_key(|day| day.date);

    let mut list = Vec::with_capacity(sorted.len() * 6);
    for day in sorted {
        let mut previous: Option<NaiveDateTime> = None;
        for (prayer, time) in Prayer::ALL.into_iter().zip(day.times) {
            let mut local = day.date.and_time(time);
            if previous.is_some_and(|before| local < before) {
                local += Duration::days(1);
            }
            previous = Some(local);
            list.push(Boundary {
                day: day.date,
                prayer,
                at: resolve(tz, local),
            });
        }
    }
    list.sort_by_key(|boundary| boundary.at);
    list
}

/// Which row the window highlights: none between Güneş and Öğle.
pub fn active_prayer(status: &Status) -> Option<Prayer> {
    status.current.filter(|prayer| *prayer != Prayer::Gunes)
}

/// `None` means the data has run out: showing nothing beats showing a wrong time.
pub fn status(list: &[Boundary], now: DateTime<Utc>) -> Option<Status> {
    let index = list.partition_point(|boundary| boundary.at <= now);
    let next = *list.get(index)?;
    let millis = (next.at - now).num_milliseconds();
    Some(Status {
        current: index.checked_sub(1).map(|i| list[i].prayer),
        next,
        remaining_secs: (millis + 999) / 1000,
    })
}

/// Rounds up, so "1 dk" stays on screen until the time actually arrives.
pub fn format_remaining(secs: i64) -> String {
    let minutes = (secs + 59) / 60;
    match (minutes / 60, minutes % 60) {
        (0, m) => format!("{m} dk"),
        (h, 0) => format!("{h} sa"),
        (h, m) => format!("{h} sa {m} dk"),
    }
}

pub fn title(status: &Status) -> String {
    format!(
        "{} {}",
        status.next.prayer.dative(),
        format_remaining(status.remaining_secs)
    )
}

/// At most two characters, for the Windows tray icon: "43", "2s", "9+".
pub fn tray_label(secs: i64) -> String {
    let minutes = (secs + 59) / 60;
    match minutes {
        0..=99 => minutes.to_string(),
        100..=599 => format!("{}s", minutes / 60),
        _ => "9+".to_string(),
    }
}

pub fn today(days: &[DayTimes], tz: Tz, now: DateTime<Utc>) -> Option<&DayTimes> {
    let date = now.with_timezone(&tz).date_naive();
    days.iter().find(|day| day.date == date)
}

/// Days of data left after today; negative when even today is missing.
pub fn days_left(days: &[DayTimes], tz: Tz, now: DateTime<Utc>) -> i64 {
    let date = now.with_timezone(&tz).date_naive();
    days.iter()
        .map(|day| (day.date - date).num_days())
        .max()
        .unwrap_or(-1)
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono_tz::{Asia::Kolkata, Europe::Berlin, Europe::Istanbul};

    fn day(date: &str, times: [&str; 6]) -> DayTimes {
        DayTimes {
            date: date.parse().unwrap(),
            times: times.map(|t| NaiveTime::parse_from_str(t, "%H:%M").unwrap()),
        }
    }

    fn sample(date: &str) -> DayTimes {
        day(date, ["06:00", "07:30", "12:50", "15:30", "18:00", "19:20"])
    }

    fn at(tz: Tz, local: &str) -> DateTime<Utc> {
        let naive = NaiveDateTime::parse_from_str(local, "%Y-%m-%d %H:%M:%S").unwrap();
        tz.from_local_datetime(&naive)
            .earliest()
            .unwrap()
            .with_timezone(&Utc)
    }

    #[test]
    fn every_interval_counts_down_to_the_next_boundary() {
        let days = [sample("2026-11-05"), sample("2026-11-06")];
        let list = boundaries(&days, Istanbul);
        let cases = [
            ("05:00:00", None, Prayer::Imsak),
            ("06:10:00", Some(Prayer::Imsak), Prayer::Gunes),
            ("09:00:00", Some(Prayer::Gunes), Prayer::Ogle),
            ("13:00:00", Some(Prayer::Ogle), Prayer::Ikindi),
            ("16:00:00", Some(Prayer::Ikindi), Prayer::Aksam),
            ("18:30:00", Some(Prayer::Aksam), Prayer::Yatsi),
        ];
        for (time, current, next) in cases {
            let now = at(Istanbul, &format!("2026-11-05 {time}"));
            let status = status(&list, now).unwrap();
            assert_eq!(status.current, current, "{time}");
            assert_eq!(status.next.prayer, next, "{time}");
        }
    }

    #[test]
    fn nothing_is_active_between_gunes_and_ogle() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let morning = status(&list, at(Istanbul, "2026-11-05 07:00:00")).unwrap();
        assert_eq!(active_prayer(&morning), Some(Prayer::Imsak));
        assert_eq!(morning.next.prayer, Prayer::Gunes);

        let forenoon = status(&list, at(Istanbul, "2026-11-05 09:00:00")).unwrap();
        assert_eq!(active_prayer(&forenoon), None);
        assert_eq!(title(&forenoon), "Öğle'ye 3 sa 50 dk");
    }

    fn reminders(entries: &[(Vakit, u32)]) -> Reminders {
        entries.iter().copied().collect()
    }

    #[test]
    fn sabah_ends_at_gunes_and_no_period_ends_at_ogle() {
        assert_eq!(Vakit::Sabah.end(), Prayer::Gunes);
        assert!(Vakit::ALL.iter().all(|vakit| vakit.end() != Prayer::Ogle));
        assert!(Vakit::ALL
            .iter()
            .all(|vakit| vakit.start() != Prayer::Gunes));
    }

    #[test]
    fn a_reminder_fires_once_at_its_moment() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let wanted = reminders(&[(Vakit::Sabah, 15)]);
        let moment = at(Istanbul, "2026-11-05 07:15:00");
        let second = Duration::seconds(1);

        assert!(due_reminders(&list, &wanted, moment - second * 2, moment - second).is_empty());
        let due = due_reminders(&list, &wanted, moment - second, moment);
        assert_eq!(due.len(), 1);
        assert_eq!(due[0].message(), "Sabah vaktinin çıkmasına 15 dakika kaldı");
        assert!(due_reminders(&list, &wanted, moment, moment + second).is_empty());
    }

    #[test]
    fn a_prayer_day_is_the_date_the_period_began() {
        let days = [sample("2026-11-05"), sample("2026-11-06")];
        let list = boundaries(&days, Istanbul);
        let after_midnight = at(Istanbul, "2026-11-06 05:50:00");
        assert_eq!(
            prayer_day(&list, Istanbul, Vakit::Yatsi, after_midnight),
            NaiveDate::from_ymd_opt(2026, 11, 5)
        );
        let afternoon = at(Istanbul, "2026-11-05 15:20:00");
        assert_eq!(
            prayer_day(&list, Istanbul, Vakit::Ogle, afternoon),
            NaiveDate::from_ymd_opt(2026, 11, 5)
        );
    }

    #[test]
    fn a_due_reminder_asks_whether_the_prayer_was_performed() {
        let due = Due {
            vakit: Vakit::Ogle,
            minutes_left: 20,
        };
        assert_eq!(
            due.question(),
            "Öğle vaktinin çıkmasına 20 dakika var. Namazı kıldın mı?"
        );
    }

    #[test]
    fn each_period_reminds_before_its_own_end() {
        let days = [sample("2026-11-05"), sample("2026-11-06")];
        let list = boundaries(&days, Istanbul);
        let cases = [
            (Vakit::Ogle, "2026-11-05 15:20:00"),
            (Vakit::Ikindi, "2026-11-05 17:50:00"),
            (Vakit::Aksam, "2026-11-05 19:10:00"),
            (Vakit::Yatsi, "2026-11-06 05:50:00"),
        ];
        for (vakit, moment) in cases {
            let now = at(Istanbul, moment);
            let due = due_reminders(
                &list,
                &reminders(&[(vakit, 10)]),
                now - Duration::seconds(1),
                now,
            );
            assert_eq!(due.len(), 1, "{moment}");
            assert_eq!(due[0].vakit, vakit);
            assert_eq!(due[0].minutes_left, 10);
        }
    }

    #[test]
    fn waking_inside_the_period_reports_the_real_time_left() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let wanted = reminders(&[(Vakit::Ogle, 30)]);
        let slept = at(Istanbul, "2026-11-05 14:00:00");
        let woke = at(Istanbul, "2026-11-05 15:18:30");
        let due = due_reminders(&list, &wanted, slept, woke);
        assert_eq!(due[0].minutes_left, 12);
    }

    #[test]
    fn waking_after_the_period_stays_silent() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let wanted = reminders(&[(Vakit::Ogle, 30)]);
        let slept = at(Istanbul, "2026-11-05 14:00:00");
        let woke = at(Istanbul, "2026-11-05 15:30:00");
        assert!(due_reminders(&list, &wanted, slept, woke).is_empty());
    }

    #[test]
    fn legacy_reminders_become_one_question_setting() {
        let migrated = ReminderSettings::from_legacy(&reminders(&[
            (Vakit::Sabah, 15),
            (Vakit::Ogle, 30),
            (Vakit::Aksam, 30),
        ]));
        assert_eq!(migrated.minutes, 30);
        assert!(migrated.ask && !migrated.notify);
        assert_eq!(
            migrated.vakits,
            BTreeSet::from([Vakit::Sabah, Vakit::Ogle, Vakit::Aksam])
        );
    }

    #[test]
    fn legacy_ties_take_the_smaller_minutes() {
        let migrated =
            ReminderSettings::from_legacy(&reminders(&[(Vakit::Sabah, 30), (Vakit::Ogle, 10)]));
        assert_eq!(migrated.minutes, 10);
    }

    #[test]
    fn empty_legacy_reminders_migrate_to_the_defaults() {
        assert_eq!(
            ReminderSettings::from_legacy(&Reminders::new()),
            ReminderSettings::default()
        );
    }

    #[test]
    fn fresh_settings_are_off_with_twenty_minutes() {
        let settings = ReminderSettings::default();
        assert!(!settings.notify && !settings.ask && settings.vakits.is_empty());
        assert_eq!(settings.minutes, 20);
    }

    #[test]
    fn minutes_outside_one_to_the_maximum_are_rejected() {
        let with = |minutes| ReminderSettings {
            minutes,
            ..Default::default()
        };
        assert!(with(1).validate().is_ok());
        assert!(with(MAX_REMINDER_MINUTES).validate().is_ok());
        assert!(with(0).validate().is_err());
        assert!(with(MAX_REMINDER_MINUTES + 1).validate().is_err());
    }

    #[test]
    fn nothing_is_scheduled_unless_a_way_of_telling_is_on() {
        let mut settings = ReminderSettings {
            vakits: BTreeSet::from([Vakit::Ogle]),
            minutes: 10,
            ..Default::default()
        };
        assert!(settings.schedule().is_empty());
        settings.notify = true;
        assert_eq!(settings.schedule(), reminders(&[(Vakit::Ogle, 10)]));
        settings.notify = false;
        settings.ask = true;
        assert_eq!(settings.schedule(), reminders(&[(Vakit::Ogle, 10)]));
    }

    #[test]
    fn notification_is_sent_per_the_toggles_and_the_question_fallback() {
        let with = |notify, ask| ReminderSettings {
            notify,
            ask,
            ..Default::default()
        };
        // notify only, ask only, both, neither; each with the question working or not.
        assert!(with(true, false).should_notify(false));
        assert!(with(true, true).should_notify(false));
        assert!(with(true, true).should_notify(true));
        assert!(!with(false, true).should_notify(false));
        assert!(with(false, true).should_notify(true));
        assert!(!with(false, false).should_notify(false));
        assert!(!with(false, false).should_notify(true));
    }

    #[test]
    fn no_reminders_means_no_notifications() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let start = at(Istanbul, "2026-11-05 00:00:00");
        let end = at(Istanbul, "2026-11-05 23:59:00");
        assert!(due_reminders(&list, &Reminders::new(), start, end).is_empty());
    }

    #[test]
    fn after_yatsi_counts_to_tomorrows_imsak_across_midnight() {
        let days = [sample("2026-11-05"), sample("2026-11-06")];
        let list = boundaries(&days, Istanbul);
        for local in ["2026-11-05 23:00:00", "2026-11-06 01:00:00"] {
            let status = status(&list, at(Istanbul, local)).unwrap();
            assert_eq!(status.current, Some(Prayer::Yatsi));
            assert_eq!(status.next.at, at(Istanbul, "2026-11-06 06:00:00"));
        }
    }

    #[test]
    fn the_exact_boundary_moves_on_to_the_next_one() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let status = status(&list, at(Istanbul, "2026-11-05 12:50:00")).unwrap();
        assert_eq!(status.current, Some(Prayer::Ogle));
        assert_eq!(status.next.prayer, Prayer::Ikindi);
    }

    #[test]
    fn remaining_time_rounds_up_to_the_minute() {
        assert_eq!(format_remaining(1), "1 dk");
        assert_eq!(format_remaining(60), "1 dk");
        assert_eq!(format_remaining(61), "2 dk");
        assert_eq!(format_remaining(3540), "59 dk");
        assert_eq!(format_remaining(3541), "1 sa");
        assert_eq!(format_remaining(3600), "1 sa");
        assert_eq!(format_remaining(3660), "1 sa 1 dk");
        assert_eq!(format_remaining(3661), "1 sa 2 dk");
        assert_eq!(format_remaining(7200), "2 sa");
    }

    #[test]
    fn tray_labels_stay_two_characters() {
        assert_eq!(tray_label(1), "1");
        assert_eq!(tray_label(99 * 60), "99");
        assert_eq!(tray_label(100 * 60), "1s");
        assert_eq!(tray_label(599 * 60), "9s");
        assert_eq!(tray_label(600 * 60), "9+");
        for minutes in 1..1500 {
            assert!(tray_label(minutes * 60).chars().count() <= 2);
        }
    }

    #[test]
    fn sub_second_remainders_do_not_round_down_to_zero() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let now = at(Istanbul, "2026-11-05 12:49:59") + Duration::milliseconds(500);
        let status = status(&list, now).unwrap();
        assert_eq!(status.remaining_secs, 1);
        assert_eq!(title(&status), "Öğle'ye 1 dk");
    }

    #[test]
    fn title_uses_the_dative_form() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        let status = status(&list, at(Istanbul, "2026-11-05 14:47:00")).unwrap();
        assert_eq!(title(&status), "İkindi'ye 43 dk");
    }

    #[test]
    fn yatsi_past_midnight_stays_after_aksam() {
        let days = [day(
            "2026-06-20",
            ["02:10", "04:00", "13:10", "17:30", "22:40", "00:30"],
        )];
        let list = boundaries(&days, Berlin);
        assert_eq!(list[5].prayer, Prayer::Yatsi);
        assert_eq!(list[5].at, at(Berlin, "2026-06-21 00:30:00"));
        assert_eq!(list[5].day, days[0].date);
        let status = status(&list, at(Berlin, "2026-06-20 23:00:00")).unwrap();
        assert_eq!(status.next.prayer, Prayer::Yatsi);
    }

    #[test]
    fn equal_consecutive_times_are_not_pushed_a_day_ahead() {
        let days = [day(
            "2026-06-20",
            ["03:00", "03:00", "13:10", "17:30", "21:00", "22:00"],
        )];
        let list = boundaries(&days, Berlin);
        assert_eq!(list[0].at, list[1].at);
    }

    #[test]
    fn times_are_read_in_the_location_zone_not_the_system_zone() {
        let days = [sample("2026-11-05")];
        assert_eq!(
            boundaries(&days, Berlin)[2].at,
            at(Berlin, "2026-11-05 12:50:00")
        );
        assert_eq!(
            boundaries(&days, Kolkata)[2].at,
            "2026-11-05T07:20:00Z".parse::<DateTime<Utc>>().unwrap()
        );
    }

    #[test]
    fn european_dst_change_shifts_the_utc_instant() {
        let days = [sample("2026-10-24"), sample("2026-10-25")];
        let list = boundaries(&days, Berlin);
        assert_eq!(list[0].at.to_rfc3339(), "2026-10-24T04:00:00+00:00");
        assert_eq!(list[6].at.to_rfc3339(), "2026-10-25T05:00:00+00:00");
    }

    #[test]
    fn dst_overlap_and_gap_still_resolve() {
        let overlap = day(
            "2026-10-25",
            ["02:30", "07:30", "12:50", "15:30", "18:00", "19:20"],
        );
        assert_eq!(
            boundaries(&[overlap], Berlin)[0].at.to_rfc3339(),
            "2026-10-25T00:30:00+00:00"
        );
        let gap = day(
            "2027-03-28",
            ["02:30", "07:30", "12:50", "15:30", "18:00", "19:20"],
        );
        assert_eq!(
            boundaries(&[gap], Berlin)[0].at.to_rfc3339(),
            "2027-03-28T01:30:00+00:00"
        );
    }

    #[test]
    fn running_out_of_data_yields_no_status() {
        let list = boundaries(&[sample("2026-11-05")], Istanbul);
        assert!(status(&list, at(Istanbul, "2026-11-05 20:00:00")).is_none());
        assert!(status(&[], at(Istanbul, "2026-11-05 20:00:00")).is_none());
    }

    #[test]
    fn today_and_days_left_use_the_location_date() {
        let days = [sample("2026-11-05"), sample("2026-11-06")];
        // Still the 5th in UTC, already the 6th in Kolkata.
        let now = "2026-11-05T19:00:00Z".parse().unwrap();
        assert_eq!(today(&days, Kolkata, now).unwrap().date, days[1].date);
        assert_eq!(today(&days, Berlin, now).unwrap().date, days[0].date);
        assert_eq!(days_left(&days, Kolkata, now), 0);
        assert_eq!(days_left(&days, Berlin, now), 1);
        assert_eq!(days_left(&[], Berlin, now), -1);
    }
}
