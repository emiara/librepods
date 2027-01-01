use crate::bluetooth::aacp::{BatteryComponent, BatteryInfo, BatteryStatus};
use dbus::arg::{PropMap, Variant};
use dbus::blocking::{BlockingSender, Connection, Proxy};
use iced::Task;
use std::collections::HashMap;
use std::time::Duration;

/// A report can omit one bud. Keep its history until it charges or disconnects.
#[derive(Default)]
pub(super) struct LowBatteryTracker {
    warned: HashMap<BatteryComponent, u8>,
}

impl LowBatteryTracker {
    pub(super) fn update<'a>(&mut self, readings: &'a [BatteryInfo]) -> Option<&'a BatteryInfo> {
        let previous = self.warned.values().copied().min();
        let mut lowest: Option<&BatteryInfo> = None;
        for reading in readings {
            let component = reading.component;
            if component == BatteryComponent::Case {
                continue;
            }
            if reading.status != BatteryStatus::NotCharging {
                self.warned.remove(&component);
                continue;
            }
            if reading.level > 100 {
                continue;
            }

            // Don't rearm a warning when a reading bounces one point above the limit.
            let last = self.warned.get(&component);
            let threshold = [5, 10, 20].into_iter().find(|&limit| {
                let margin = u8::from(last.is_some_and(|&value| value <= limit));
                reading.level <= limit + margin
            });
            if let Some(limit) = threshold {
                self.warned.insert(component, limit);
                if lowest.is_none_or(|other| reading.level < other.level) {
                    lowest = Some(reading);
                }
            } else {
                self.warned.remove(&component);
            }
        }

        let current = self.warned.values().copied().min()?;
        if previous.is_none_or(|old| current < old) {
            lowest
        } else {
            None
        }
    }
}

pub(super) fn notify(mac: &str, name: &str, reading: &BatteryInfo) -> Task<()> {
    let name = name.trim();
    let name = if name.is_empty()
        || name.eq_ignore_ascii_case(mac)
        || name.chars().any(char::is_control)
    {
        "AirPods"
    } else {
        name
    };
    let level = reading.level;
    let body = match reading.component {
        BatteryComponent::Left => format!("Left AirPod at {level}%"),
        BatteryComponent::Right => format!("Right AirPod at {level}%"),
        BatteryComponent::Headphone => format!("{level}% remaining"),
        BatteryComponent::Case => return Task::none(),
    };
    let summary = format!("Low battery on {name}");
    Task::future(async move {
        // A slow or missing desktop notification service must not stall the UI or Bluetooth.
        let result = tokio::task::spawn_blocking(move || {
            send_notification(&Connection::new_session()?, &summary, &body)
        })
        .await;
        match result {
            Ok(Ok(())) => {}
            Ok(Err(error)) => log::warn!("Could not show low battery notification: {error}"),
            Err(error) => log::warn!("Low battery notification task failed: {error}"),
        }
    })
}

fn send_notification(
    bus: &impl BlockingSender,
    summary: &str,
    body: &str,
) -> Result<(), dbus::Error> {
    const SERVICE: &str = "org.freedesktop.Notifications";
    let proxy = Proxy::new(
        SERVICE,
        "/org/freedesktop/Notifications",
        Duration::from_secs(2),
        bus,
    );
    let mut hints = PropMap::new();
    hints.insert("suppress-sound".into(), Variant(Box::new(true)));
    hints.insert("transient".into(), Variant(Box::new(true)));
    hints.insert(
        "desktop-entry".into(),
        Variant(Box::new("me.kavishdevar.librepods".to_owned())),
    );
    let _: (u32,) = proxy.method_call(
        SERVICE,
        "Notify",
        (
            "LibrePods",
            0u32,
            "battery-low",
            summary,
            body,
            Vec::<String>::new(),
            hints,
            8_000i32,
        ),
    )?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bluetooth::aacp::{AACPEvent, AACPManager, BatteryComponent::*};
    use dbus::arg::prop_cast;

    fn reading(component: BatteryComponent, level: u8) -> BatteryInfo {
        BatteryInfo {
            component,
            level,
            status: BatteryStatus::NotCharging,
        }
    }

    #[test]
    fn warns_at_each_threshold_once_despite_one_point_fluctuations() {
        let mut tracker = LowBatteryTracker::default();
        let levels = [100, 21, 20, 20, 21, 20, 19, 11, 10, 11, 10, 6, 5, 6, 5, 0];
        let warnings: Vec<_> = levels
            .into_iter()
            .filter_map(|level| tracker.update(&[reading(Left, level)]).map(|b| b.level))
            .collect();
        assert_eq!(warnings, [20, 10, 5]);
    }

    #[test]
    fn first_low_report_and_skipped_thresholds_use_the_actual_level() {
        let mut tracker = LowBatteryTracker::default();
        for level in [17, 4] {
            let report = [reading(Headphone, level)];
            assert_eq!(tracker.update(&report), Some(&report[0]));
            assert_eq!(tracker.update(&report), None);
        }
    }

    #[test]
    fn warns_for_the_lowest_bud_once_even_when_the_other_bud_catches_up() {
        let mut tracker = LowBatteryTracker::default();
        let pair = [reading(Left, 19), reading(Right, 9), reading(Case, 1)];
        assert_eq!(tracker.update(&pair), Some(&pair[1]));
        assert_eq!(tracker.update(&[reading(Left, 10)]), None);
        assert_eq!(tracker.update(&[reading(Right, 8)]), None);
        let partial = [reading(Left, 5)];
        assert_eq!(tracker.update(&partial), Some(&partial[0]));
    }

    #[test]
    fn missing_invalid_and_case_reports_do_not_trigger_or_rearm() {
        let mut tracker = LowBatteryTracker::default();
        let low = [reading(Left, 9)];
        assert_eq!(tracker.update(&low), Some(&low[0]));
        assert_eq!(tracker.update(&[]), None);
        assert_eq!(
            tracker.update(&[reading(Left, 127), reading(Case, 2)]),
            None
        );
        assert_eq!(tracker.update(&low), None);
    }

    #[test]
    fn charging_and_disconnected_buds_do_not_override_an_active_bud() {
        let mut tracker = LowBatteryTracker::default();
        let pair = [
            BatteryInfo {
                status: BatteryStatus::Charging,
                ..reading(Left, 2)
            },
            reading(Right, 14),
        ];
        assert_eq!(tracker.update(&pair), Some(&pair[1]));
        let disconnected = BatteryInfo {
            status: BatteryStatus::Disconnected,
            ..reading(Right, 0)
        };
        assert_eq!(tracker.update(&[disconnected]), None);
        assert_eq!(tracker.update(&pair), Some(&pair[1]));
    }

    #[test]
    fn recharging_rearms_only_the_thresholds_the_battery_recovered_past() {
        let mut tracker = LowBatteryTracker::default();
        let warnings: Vec<_> = [4, 15, 14, 10, 90, 19]
            .into_iter()
            .filter_map(|level| tracker.update(&[reading(Left, level)]).map(|b| b.level))
            .collect();
        assert_eq!(warnings, [4, 10, 19]);
    }

    #[tokio::test]
    async fn an_optimized_charging_packet_releases_the_low_buds_threshold() {
        let manager = AACPManager::new();
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel();
        manager.set_event_channel(tx).await;
        let mut tracker = LowBatteryTracker::default();
        tracker.update(&[reading(Left, 4)]);
        manager
            .receive_packet(&[
                4, 0, 4, 0, 4, 0, 2, 4, 1, 5, 5, 1, // Left, optimized charging
                2, 1, 16, 2, 1, // Right, in use
            ])
            .await;
        let AACPEvent::BatteryInfo(report) = rx.try_recv().unwrap() else {
            panic!("expected battery report")
        };
        assert_eq!(report[0].status, BatteryStatus::Charging);
        assert_eq!(tracker.update(&report), None);
        let right = [reading(Right, 10)];
        assert_eq!(tracker.update(&right), Some(&right[0]));
    }

    #[test]
    fn desktop_notification_is_silent_temporary_and_time_limited() {
        struct Desktop;
        impl BlockingSender for Desktop {
            fn send_with_reply_and_block(
                &self,
                mut message: dbus::Message,
                timeout: Duration,
            ) -> Result<dbus::Message, dbus::Error> {
                assert_eq!(
                    message.destination().unwrap(),
                    "org.freedesktop.Notifications"
                );
                assert_eq!(message.member().unwrap(), "Notify");
                assert!(timeout <= Duration::from_secs(2));
                type Arguments = (
                    String,
                    u32,
                    String,
                    String,
                    String,
                    Vec<String>,
                    PropMap,
                    i32,
                );
                let (app, id, _, title, body, actions, hints, duration): Arguments =
                    message.read_all().unwrap();
                assert_eq!(app, "LibrePods");
                assert_eq!(id, 0);
                assert_eq!(title, "Low battery on Max");
                assert_eq!(body, "5% remaining");
                assert!(actions.is_empty());
                assert_eq!(prop_cast::<bool>(&hints, "suppress-sound"), Some(&true));
                assert_eq!(prop_cast::<bool>(&hints, "transient"), Some(&true));
                assert!(duration > 0);
                message.set_serial(1);
                Ok(message.method_return().append1(1u32))
            }
        }
        send_notification(&Desktop, "Low battery on Max", "5% remaining").unwrap();
    }
}
