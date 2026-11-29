const MIN_EASE: f64 = 1.3;
const DEFAULT_EASE: f64 = 2.5;
const MAX_INTERVAL_DAYS: f64 = 36_500.0;

/// Simple SM-2 schedule. Quality is clamped to 0..=5.
pub fn review(interval: i32, ease: f64, quality: u8) -> (i32, f64) {
    let base_ease = if ease.is_finite() {
        ease.max(MIN_EASE)
    } else {
        DEFAULT_EASE
    };
    let q = f64::from(quality.min(5));
    let mut e = base_ease + (0.1 - (5.0 - q) * (0.08 + (5.0 - q) * 0.02));
    if !e.is_finite() || e < MIN_EASE {
        e = MIN_EASE;
    }
    if quality < 3 {
        return (1, e);
    }
    let next = match interval {
        i if i <= 0 => 1,
        1 => 6,
        i => (f64::from(i) * e).round().clamp(1.0, MAX_INTERVAL_DAYS) as i32,
    };
    (next, e)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn failed_recall_resets_interval_and_clamps_ease() {
        let (interval, ease) = review(15, 1.3, 0);
        assert_eq!(interval, 1);
        assert!((ease - 1.3).abs() < 1e-9);

        let (interval2, ease2) = review(10, 2.5, 2);
        assert_eq!(interval2, 1);
        assert!((ease2 - 2.18).abs() < 1e-9);
    }

    #[test]
    fn successful_recall_progresses_sm2_schedule() {
        assert_eq!(review(0, 2.5, 4).0, 1);
        assert_eq!(review(-3, 2.5, 3).0, 1);
        assert_eq!(review(1, 2.5, 4).0, 6);
        let (interval, ease) = review(6, 2.5, 5);
        assert_eq!(interval, 16);
        assert!((ease - 2.6).abs() < 1e-9);
    }

    #[test]
    fn clamps_quality_non_finite_ease_and_max_interval() {
        let clamped_q = review(6, 2.5, 99);
        let max_q = review(6, 2.5, 5);
        assert_eq!(clamped_q.0, max_q.0);
        assert!((clamped_q.1 - max_q.1).abs() < 1e-9);

        let nan_ease = review(6, f64::NAN, 4);
        assert_eq!(nan_ease.0, 15);
        assert!((nan_ease.1 - 2.5).abs() < 1e-9);

        let capped = review(30_000, 2.5, 5);
        assert_eq!(capped.0, 36_500);
    }
}
