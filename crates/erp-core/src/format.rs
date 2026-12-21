//! Numbers, dates and durations as this site writes them.

use crate::meta::DocField;
use crate::value::{Doc, cint, flt, get_text, text, truthy};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Formats {
    pub number: String,
    pub date: String,
    pub float_precision: usize,
    pub currency_precision: usize,
    pub currency: String,
    /// Currency code to symbol.
    pub symbols: BTreeMap<String, String>,
}

impl Default for Formats {
    fn default() -> Self {
        let symbols = [("INR", "₹"), ("USD", "$"), ("EUR", "€"), ("GBP", "£")];
        Self {
            number: "#,##,###.##".into(),
            date: "dd-mm-yyyy".into(),
            float_precision: 3,
            currency_precision: 2,
            currency: "INR".into(),
            symbols: symbols.map(|(a, b)| (a.to_string(), b.to_string())).into(),
        }
    }
}

fn separators(format: &str) -> (&'static str, &'static str) {
    match format {
        "#.###,##" => (".", ","),
        "# ###.##" => (" ", "."),
        "# ###,##" => (" ", ","),
        "#'###.##" => ("'", "."),
        "#.########" | "#.###" => ("", "."),
        _ => (",", "."),
    }
}

impl Formats {
    pub fn number(&self, value: f64, decimals: usize) -> String {
        let (group, point) = separators(&self.number);
        let indian = self.number.starts_with("#,##,");
        let s = format!("{:.*}", decimals, value.abs());
        let (int, frac) = s.split_once('.').unwrap_or((&s, ""));
        let mut out = String::new();
        // "-0.00" is not a number anyone wants to see.
        if value < 0.0 && s.chars().any(|c| ('1'..='9').contains(&c)) {
            out.push('-');
        }
        for (i, c) in int.chars().enumerate() {
            let left = int.len() - i;
            let split = if indian {
                left == 3 || (left > 3 && left % 2 == 1)
            } else {
                left % 3 == 0
            };
            if i > 0 && split {
                out.push_str(group);
            }
            out.push(c);
        }
        if !frac.is_empty() {
            out.push_str(point);
            out.push_str(frac);
        }
        out
    }

    /// Up to the site's float precision, without trailing zeros: 5, 2.5, 0.125.
    pub fn float(&self, value: f64) -> String {
        let s = self.number(value, self.float_precision);
        let (_, point) = separators(&self.number);
        if self.float_precision == 0 {
            return s;
        }
        let trimmed = s.trim_end_matches('0');
        trimmed.strip_suffix(point).unwrap_or(trimmed).to_string()
    }

    pub fn currency(&self, value: f64, code: &str) -> String {
        let code = if code.is_empty() {
            &self.currency
        } else {
            code
        };
        let symbol = self.symbols.get(code).map_or(code, String::as_str);
        let n = self.number(value, self.currency_precision);
        match n.strip_prefix('-') {
            Some(abs) => format!("-{symbol} {abs}"),
            None => format!("{symbol} {n}"),
        }
    }

    /// `2026-12-21` in the site's order. Anything else is returned unchanged.
    pub fn date(&self, iso: &str) -> String {
        let parts: Vec<&str> = iso.get(..10).unwrap_or(iso).split('-').collect();
        match parts[..] {
            [y, m, d] if y.len() == 4 => self
                .date
                .replace("yyyy", y)
                .replace("mm", m)
                .replace("dd", d),
            _ => iso.to_string(),
        }
    }

    pub fn datetime(&self, iso: &str) -> String {
        match iso.get(11..16) {
            Some(time) => format!("{} {time}", self.date(iso)),
            None => self.date(iso),
        }
    }

    /// Text for a field's value in lists and read-only forms.
    pub fn field(&self, df: &DocField, value: &Value, doc: &Doc) -> String {
        if value.is_null() || value == "" {
            return String::new();
        }
        match df.fieldtype.as_str() {
            // options names the field holding the currency. "Company:company:default_currency"
            // means the company's own.
            "Currency" if df.options.contains(':') => self.currency(flt(value), ""),
            "Currency" => self.currency(flt(value), &get_text(doc, &df.options)),
            "Float" => self.float(flt(value)),
            "Percent" => format!("{}%", self.float(flt(value))),
            "Int" | "Long Int" => cint(value).to_string(),
            "Check" => if truthy(value) { "Yes" } else { "No" }.into(),
            "Date" => self.date(&text(value)),
            "Datetime" => self.datetime(&text(value)),
            "Time" => short_time(&text(value)),
            "Duration" => duration(cint(value)),
            "Rating" => format!("{:.1} / 5", flt(value) * 5.0),
            "Text Editor" | "HTML Editor" | "Small Text" | "Text" | "Long Text"
            | "Markdown Editor" | "HTML" => crate::html::strip_html(&text(value)),
            "Password" => "••••••".into(),
            _ => text(value),
        }
    }
}

pub fn short_time(s: &str) -> String {
    let mut p = s.split(':');
    match (p.next(), p.next()) {
        (Some(h), Some(m)) => format!("{h:0>2}:{m}"),
        _ => s.to_string(),
    }
}

/// `1d 2h 3m`; seconds only when there is nothing bigger to say.
pub fn duration(secs: i64) -> String {
    let units = [
        (secs / 86400, 'd'),
        (secs % 86400 / 3600, 'h'),
        (secs % 3600 / 60, 'm'),
    ];
    let parts: Vec<String> = units
        .iter()
        .filter(|(n, _)| *n > 0)
        .map(|(n, u)| format!("{n}{u}"))
        .collect();
    if parts.is_empty() {
        format!("{}s", secs % 60)
    } else {
        parts.join(" ")
    }
}

/// Running clock for a job timer: `01:05:09`.
pub fn clock(secs: i64) -> String {
    let s = secs.max(0);
    format!("{:02}:{:02}:{:02}", s / 3600, s % 3600 / 60, s % 60)
}

/// Seconds since the epoch for `YYYY-MM-DD[ HH:MM:SS]`, read as UTC. Only differences and calendar
/// steps are meaningful.
pub fn parse_datetime(s: &str) -> Option<i64> {
    let y: i64 = s.get(..4)?.parse().ok()?;
    let m: i64 = s.get(5..7)?.parse().ok()?;
    let d: i64 = s.get(8..10)?.parse().ok()?;
    let part =
        |r: std::ops::Range<usize>| s.get(r).and_then(|x| x.parse::<i64>().ok()).unwrap_or(0);
    // Days from civil, by Howard Hinnant.
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let days = era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468;
    Some(days * 86400 + part(11..13) * 3600 + part(14..16) * 60 + part(17..19))
}

pub fn format_datetime(epoch: i64) -> String {
    let secs = epoch.rem_euclid(86400);
    let z = epoch.div_euclid(86400) + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = yoe + era * 400 + i64::from(m <= 2);
    format!(
        "{y:04}-{m:02}-{d:02} {:02}:{:02}:{:02}",
        secs / 3600,
        secs % 3600 / 60,
        secs % 60
    )
}

/// "5 min ago". Both arguments are site-local timestamps.
pub fn ago(then: &str, now: &str, formats: &Formats) -> String {
    let (Some(a), Some(b)) = (parse_datetime(then), parse_datetime(now)) else {
        return then.to_string();
    };
    match b - a {
        s if s < 60 => "just now".into(),
        s if s < 3600 => format!("{} min ago", s / 60),
        s if s < 86400 => format!("{} h ago", s / 3600),
        s if s < 7 * 86400 => format!("{} d ago", s / 86400),
        _ => formats.date(then),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn numbers() {
        let f = Formats::default();
        assert_eq!(f.currency(12_345_678.5, ""), "₹ 1,23,45,678.50");
        assert_eq!(f.currency(-999.0, "USD"), "-$ 999.00");
        assert_eq!(f.number(100_000.0, 0), "1,00,000");
        assert_eq!(f.number(-0.001, 2), "0.00");
        assert_eq!(
            [2.5, 100.0, 0.1254, 0.0].map(|n| f.float(n)),
            ["2.5", "100", "0.125", "0"]
        );
        let us = Formats {
            number: "#,###.##".into(),
            ..f.clone()
        };
        assert_eq!(us.number(1_234_567.891, 2), "1,234,567.89");
        let eu = Formats {
            number: "#.###,##".into(),
            ..f
        };
        assert_eq!(eu.float(1234.5), "1.234,5");
    }

    #[test]
    fn dates() {
        let f = Formats::default();
        assert_eq!(f.date("2026-12-21"), "21-12-2026");
        assert_eq!(f.datetime("2026-12-21 09:05:00.123"), "21-12-2026 09:05");
        assert_eq!(f.date("garbage"), "garbage");
        for s in [
            "1970-01-01 00:00:00",
            "2000-02-29 23:59:59",
            "2026-12-21 12:18:59",
        ] {
            assert_eq!(parse_datetime(s).map(format_datetime).as_deref(), Some(s));
        }
        assert_eq!(
            ago("2026-12-21 10:00:00", "2026-12-21 10:05:30", &f),
            "5 min ago"
        );
        assert_eq!(
            (duration(93_780), clock(3909)),
            ("1d 2h 3m".into(), "01:05:09".into())
        );
    }

    #[test]
    fn field_values() {
        let f = Formats::default();
        let doc = json!({"currency": "USD"});
        let show = |t: &str, o: &str, v: Value| {
            let df = DocField {
                fieldtype: t.into(),
                options: o.into(),
                ..Default::default()
            };
            f.field(&df, &v, doc.as_object().unwrap())
        };
        assert_eq!(show("Currency", "currency", json!(5)), "$ 5.00");
        assert_eq!(
            show("Currency", "Company:company:default_currency", json!(5)),
            "₹ 5.00"
        );
        assert_eq!(show("Check", "", json!(1)), "Yes");
        assert_eq!(show("Time", "", json!("9:05:00")), "09:05");
    }
}
