//! Query and script reports: their filters, columns and rows.

use crate::meta::DocField;
use crate::value::{Doc, text};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Table {
    pub columns: Vec<DocField>,
    pub rows: Vec<Doc>,
    pub chart: Value,
    pub message: String,
    pub has_total_row: bool,
}

fn scrub(label: &str) -> String {
    label.trim().to_lowercase().replace([' ', '-'], "_")
}

/// Columns come as objects, or as `Label:Type/Options:Width`.
fn column(v: &Value) -> DocField {
    let mut df: DocField = match v {
        Value::String(s) => {
            let mut parts = s.split(':');
            let label = parts.next().unwrap_or("").to_string();
            let (fieldtype, options) = match parts.next().unwrap_or("").split_once('/') {
                Some((t, o)) => (t.to_string(), o.to_string()),
                None => (s.split(':').nth(1).unwrap_or("").to_string(), String::new()),
            };
            DocField {
                fieldname: scrub(&label),
                label,
                fieldtype,
                options,
                ..Default::default()
            }
        }
        v => serde_json::from_value(v.clone()).unwrap_or_default(),
    };
    if df.fieldname.is_empty() {
        df.fieldname = scrub(&df.label);
    }
    if df.fieldtype.is_empty() {
        df.fieldtype = "Data".into();
    }
    df.label = crate::html::strip_html(&df.label);
    df
}

impl Table {
    pub fn from_response(v: &Value) -> Table {
        let array = |k: &str| {
            v.get(k)
                .and_then(Value::as_array)
                .map_or(&[][..], Vec::as_slice)
        };
        let columns: Vec<DocField> = array("columns").iter().map(column).collect();
        let rows: Vec<Doc> = array("result")
            .iter()
            .filter_map(|r| match r {
                Value::Object(o) => Some(o.clone()),
                Value::Array(cells) => Some(
                    columns
                        .iter()
                        .zip(cells)
                        .map(|(c, v)| (c.fieldname.clone(), v.clone()))
                        .collect(),
                ),
                _ => None,
            })
            .collect();
        Table {
            columns: columns.into_iter().filter(|c| !c.hidden).collect(),
            has_total_row: v.get("add_total_row").is_some_and(crate::value::truthy)
                && !rows.is_empty(),
            rows,
            chart: v.get("chart").cloned().unwrap_or(Value::Null),
            message: crate::html::strip_html(&v.get("message").map(text).unwrap_or_default()),
        }
    }
}

/// Where a filter's default comes from. The phone knows today and the user's defaults.
#[derive(Debug, Clone, Copy)]
pub struct Now<'a> {
    pub today: &'a str,
    pub defaults: &'a Doc,
}

/// Read the filters out of a report's JavaScript without running it.
///
/// Report filters exist only in script. Most are plain object literals, which is all this reads.
/// A report whose filters are built by code comes back with fewer filters or none, and the server
/// then says which one it misses.
pub fn parse_filters(script: &str, now: Now) -> Vec<DocField> {
    let src = strip_comments(script);
    let mut out: Vec<DocField> = Vec::new();
    // Many other reports borrow only its formatter, which says nothing about filters.
    let shared = "erpnext.financial_statements";
    if src
        .match_indices(shared)
        .any(|(i, _)| !src[i + shared.len()..].starts_with(['.', '_']))
    {
        out.extend(financial_filters(now));
    }
    if src.contains("erpnext.sales_trends_filters") {
        out.extend(trend_filters(now, "Customer", "\nTerritory"));
    }
    if src.contains("erpnext.purchase_trends_filters") {
        out.extend(trend_filters(now, "Supplier", ""));
    }
    if src.contains("erpnext.get_subcontracting_inward_report_filters") {
        out.extend(period_filters(now));
    }
    let mut rest = src.as_str();
    while let Some(i) = rest.find("fieldname") {
        // Step back to the brace that opens this object, then read the whole object.
        let object = rest[..i]
            .rfind('{')
            .and_then(|open| balanced(&rest[open..]).map(|o| (open, o)));
        let Some((open, object)) = object else {
            rest = &rest[i + 9..];
            continue;
        };
        if let Some(df) = filter_from(object, now)
            && !out.iter().any(|f| f.fieldname == df.fieldname)
        {
            out.push(df);
        }
        rest = &rest[(open + object.len()).max(i + 9)..];
    }
    out
}

fn filter_from(object: &str, now: Now) -> Option<DocField> {
    let mut df = DocField::default();
    for (key, raw) in entries(&object[1..object.len() - 1]) {
        match key.as_str() {
            "fieldname" => df.fieldname = string(raw)?,
            "fieldtype" => df.fieldtype = string(raw)?,
            "label" => df.label = string(raw).unwrap_or_default(),
            "reqd" => df.reqd = matches!(raw, "1" | "true"),
            "hidden" => df.hidden = matches!(raw, "1" | "true"),
            "options" => df.options = options(raw),
            "default" => df.default = default(raw, now),
            _ => {}
        }
    }
    let known = !df.fieldname.is_empty() && !df.fieldtype.is_empty();
    known.then_some(df)
}

/// Balanced text starting at an opening bracket, including both brackets.
fn balanced(s: &str) -> Option<&str> {
    let mut depth = 0usize;
    let mut quote: Option<char> = None;
    let mut escaped = false;
    for (i, c) in s.char_indices() {
        if let Some(q) = quote {
            match c {
                _ if escaped => escaped = false,
                '\\' => escaped = true,
                _ if c == q => quote = None,
                _ => {}
            }
            continue;
        }
        match c {
            '"' | '\'' | '`' => quote = Some(c),
            '{' | '[' | '(' => depth += 1,
            '}' | ']' | ')' => {
                depth = depth.checked_sub(1)?;
                if depth == 0 {
                    return Some(&s[..=i]);
                }
            }
            _ => {}
        }
    }
    None
}

/// Split on commas that are not inside brackets or quotes.
fn split_top(s: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let (mut start, mut i) = (0, 0);
    while let Some(c) = s[i..].chars().next() {
        match c {
            '{' | '[' | '(' => match balanced(&s[i..]) {
                Some(b) => i += b.len(),
                None => break,
            },
            '"' | '\'' | '`' => {
                let mut escaped = false;
                let close = s[i + 1..].char_indices().find(|(_, x)| {
                    let hit = !escaped && *x == c;
                    escaped = !escaped && *x == '\\';
                    hit
                });
                match close {
                    Some((n, _)) => i += n + 2,
                    None => break,
                }
            }
            ',' => {
                out.push(s[start..i].trim());
                i += 1;
                start = i;
            }
            _ => i += c.len_utf8(),
        }
    }
    out.push(s[start..].trim());
    out.retain(|p| !p.is_empty());
    out
}

fn entries(body: &str) -> Vec<(String, &str)> {
    split_top(body)
        .into_iter()
        .filter_map(|part| {
            let (k, v) = part.split_once(':')?;
            Some((k.trim().trim_matches(['"', '\'']).to_string(), v.trim()))
        })
        .collect()
}

/// `"x"`, `'x'`, `__("x")`, `__("x", null, "context")`
fn string(raw: &str) -> Option<String> {
    let raw = match raw.strip_prefix("__(") {
        Some(inner) => split_top(inner.strip_suffix(')')?).first().copied()?,
        None => raw,
    };
    let q = raw
        .chars()
        .next()
        .filter(|c| matches!(c, '"' | '\'' | '`'))?;
    Some(raw.strip_prefix(q)?.strip_suffix(q)?.replace("\\n", "\n"))
}

fn options(raw: &str) -> String {
    if let Some(s) = string(raw) {
        return s;
    }
    let Some(list) = raw.strip_prefix('[').and_then(|r| r.strip_suffix(']')) else {
        return String::new();
    };
    let values = split_top(list)
        .into_iter()
        .filter_map(|item| match item.strip_prefix('{') {
            Some(o) => entries(o.strip_suffix('}')?)
                .into_iter()
                .find(|(k, _)| k == "value")
                .and_then(|(_, v)| string(v)),
            None => string(item).or_else(|| item.parse::<f64>().ok().map(|_| item.to_string())),
        });
    values.collect::<Vec<_>>().join("\n")
}

fn shift(date: &str, months: i64, days: i64) -> Option<String> {
    let mut it = date.split('-').map(|p| p.parse::<i64>().ok());
    let (y, m, d) = (it.next()??, it.next()??, it.next()??);
    if !(1..=9999).contains(&y)
        || !(1..=12).contains(&m)
        || !(1..=31).contains(&d)
        || months.unsigned_abs() > 12000
        || days.unsigned_abs() > 365000
    {
        return None;
    }
    let total = y * 12 + m - 1 + months;
    let (y, m) = (total.div_euclid(12), total.rem_euclid(12) + 1);
    let leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0;
    let last = match m {
        2 => 28 + i64::from(leap),
        4 | 6 | 9 | 11 => 30,
        _ => 31,
    };
    let base = crate::format::parse_datetime(&format!("{y:04}-{m:02}-{:02}", d.min(last)))?;
    Some(
        crate::format::format_datetime(base + days * 86400)
            .get(..10)?
            .to_string(),
    )
}

/// Start and end of the financial year. The site's own dates move with the current year; without
/// them the calendar year is used.
fn fiscal_year(now: Now) -> (String, String) {
    let own = |k: &str| now.defaults.get(k).map(text).filter(|d| d.len() == 10);
    let year = now.today.get(..4).unwrap_or("2000");
    (
        own("year_start_date").unwrap_or_else(|| format!("{year}-01-01")),
        own("year_end_date").unwrap_or_else(|| format!("{year}-12-31")),
    )
}

fn default(raw: &str, now: Now) -> String {
    if let Some(s) = string(raw) {
        return s;
    }
    if raw.parse::<f64>().is_ok() {
        return raw.to_string();
    }
    let user = |k: &str| now.defaults.get(k).map(text).unwrap_or_default();
    let call: String = raw.chars().filter(|c| !c.is_whitespace()).collect();
    let call = call.trim_start_matches("frappe.");
    let is_today = |s: &str| {
        [
            "datetime.get_today()",
            "datetime.nowdate()",
            "datetime.now_date()",
        ]
        .contains(&s.trim_start_matches("frappe."))
    };
    if is_today(call) {
        return now.today.to_string();
    }
    for (prefix, by_month) in [
        ("datetime.add_months(", true),
        ("datetime.add_days(", false),
    ] {
        if let Some((date, n)) = call
            .strip_prefix(prefix)
            .and_then(|r| r.strip_suffix(')'))
            .and_then(|r| r.rsplit_once(','))
            && is_today(date)
            && let Ok(n) = n.parse::<i64>()
        {
            return if by_month {
                shift(now.today, n, 0)
            } else {
                shift(now.today, 0, n)
            }
            .unwrap_or_default();
        }
    }
    for prefix in [
        "defaults.get_user_default(",
        "defaults.get_default(",
        "defaults.get_global_default(",
    ] {
        if let Some(key) = call
            .strip_prefix(prefix)
            .and_then(|r| r.strip_suffix(')'))
            .and_then(string)
        {
            return user(&key.to_lowercase());
        }
    }
    let month = now.today.get(..8).unwrap_or("");
    match call {
        "datetime.month_start()" => format!("{month}01"),
        "datetime.month_end()" => shift(&format!("{month}01"), 1, -1).unwrap_or_default(),
        "datetime.year_start()" => format!("{}-01-01", now.today.get(..4).unwrap_or("")),
        c if c.starts_with("erpnext.utils.get_fiscal_year(") => match c {
            c if c.ends_with("[1]") => fiscal_year(now).0,
            c if c.ends_with("[2]") => fiscal_year(now).1,
            _ => user("fiscal_year"),
        },
        _ => String::new(),
    }
}

/// Balance Sheet, Profit and Loss and Cash Flow share these through a helper script.
fn financial_filters(now: Now) -> Vec<DocField> {
    let (from, to) = fiscal_year(now);
    let get = |k: &str| now.defaults.get(k).map(text).unwrap_or_default();
    let fields = json!([
        {"fieldname": "company", "label": "Company", "fieldtype": "Link", "options": "Company", "reqd": 1, "default": get("company")},
        {"fieldname": "filter_based_on", "label": "Filter Based On", "fieldtype": "Select", "options": "Fiscal Year\nDate Range", "default": "Date Range", "reqd": 1},
        {"fieldname": "period_start_date", "label": "Start Date", "fieldtype": "Date", "default": from},
        {"fieldname": "period_end_date", "label": "End Date", "fieldtype": "Date", "default": to},
        {"fieldname": "from_fiscal_year", "label": "Start Year", "fieldtype": "Link", "options": "Fiscal Year", "default": get("fiscal_year")},
        {"fieldname": "to_fiscal_year", "label": "End Year", "fieldtype": "Link", "options": "Fiscal Year", "default": get("fiscal_year")},
        {"fieldname": "periodicity", "label": "Periodicity", "fieldtype": "Select", "options": "Monthly\nQuarterly\nHalf-Yearly\nYearly", "default": "Yearly", "reqd": 1},
        {"fieldname": "accumulated_values", "label": "Accumulated Values", "fieldtype": "Check", "default": "1"}
    ]);
    serde_json::from_value(fields).unwrap_or_default()
}

/// The "Trends" reports of selling and buying share these the same way.
fn trend_filters(now: Now, party: &str, more: &str) -> Vec<DocField> {
    let get = |k: &str| now.defaults.get(k).map(text).unwrap_or_default();
    let fields = json!([
        {"fieldname": "company", "label": "Company", "fieldtype": "Link", "options": "Company", "reqd": 1, "default": get("company")},
        {"fieldname": "period", "label": "Period", "fieldtype": "Select", "options": "Monthly\nQuarterly\nHalf-Yearly\nYearly", "reqd": 1, "default": "Monthly"},
        {"fieldname": "based_on", "label": "Based On", "fieldtype": "Select", "options": format!("Item\nItem Group\n{party}\n{party} Group{more}\nProject"), "reqd": 1, "default": "Item"},
        {"fieldname": "group_by", "label": "Group By", "fieldtype": "Select", "options": format!("Item\n{party}")},
        {"fieldname": "fiscal_year", "label": "Fiscal Year", "fieldtype": "Link", "options": "Fiscal Year", "reqd": 1, "default": get("fiscal_year")},
        {"fieldname": "item_code", "label": "Item", "fieldtype": "MultiSelectList", "options": "Item"}
    ]);
    serde_json::from_value(fields).unwrap_or_default()
}

fn period_filters(now: Now) -> Vec<DocField> {
    let company = now.defaults.get("company").map(text).unwrap_or_default();
    let fields = json!([
        {"fieldname": "company", "label": "Company", "fieldtype": "Link", "options": "Company", "reqd": 1, "default": company},
        {"fieldname": "from_date", "label": "From Date", "fieldtype": "Date", "reqd": 1, "default": shift(now.today, -1, 0).unwrap_or_default()},
        {"fieldname": "to_date", "label": "To Date", "fieldtype": "Date", "reqd": 1, "default": now.today},
        {"fieldname": "customer", "label": "Customer", "fieldtype": "Link", "options": "Customer"}
    ]);
    serde_json::from_value(fields).unwrap_or_default()
}

fn strip_comments(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut quote: Option<char> = None;
    let mut chars = s.chars().peekable();
    while let Some(c) = chars.next() {
        match (quote, c) {
            (Some(_), '\\') => {
                out.push(c);
                out.extend(chars.next());
                continue;
            }
            (Some(q), _) if c == q => quote = None,
            (None, '"' | '\'' | '`') => quote = Some(c),
            (None, '/') if chars.peek() == Some(&'/') => {
                while chars.next_if(|c| *c != '\n').is_some() {}
                continue;
            }
            (None, '/') if chars.peek() == Some(&'*') => {
                let mut last = ' ';
                for c in chars.by_ref().skip(1) {
                    if last == '*' && c == '/' {
                        break;
                    }
                    last = c;
                }
                continue;
            }
            _ => {}
        }
        out.push(c);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn columns_and_rows() {
        let t = Table::from_response(&json!({
            "columns": ["Item Code:Link/Item:150", {"label": "Qty", "fieldtype": "Float", "fieldname": "qty"}, {"fieldname": "x", "hidden": 1}],
            "result": [["A", 5, 1], {"item_code": "B", "qty": 2}, null],
            "add_total_row": 1,
        }));
        assert_eq!(t.columns.len(), 2);
        assert_eq!(
            (
                t.columns[0].fieldname.as_str(),
                t.columns[0].options.as_str()
            ),
            ("item_code", "Item")
        );
        assert_eq!(t.rows.len(), 2);
        assert_eq!(t.rows[0]["qty"], json!(5));
    }

    #[test]
    fn a_borrowed_formatter_brings_no_filters() {
        let now = Now {
            today: "2026-03-31",
            defaults: &Doc::new(),
        };
        let own = r#"{filters: [{fieldname: "company", fieldtype: "MultiSelectList"}], formatter: erpnext.financial_statements.formatter}"#;
        let f = parse_filters(own, now);
        assert_eq!((f.len(), f[0].fieldtype.as_str()), (1, "MultiSelectList"));
        let whole = "frappe.query_reports[x] = $.extend({}, erpnext.financial_statements);";
        assert_eq!(parse_filters(whole, now).len(), 8);
    }

    #[test]
    fn shared_trend_filters() {
        let defaults = Doc::from_iter([("fiscal_year".to_string(), json!("2026"))]);
        let now = Now {
            today: "2026-03-31",
            defaults: &defaults,
        };
        let f = parse_filters(
            r#"frappe.query_reports["X"] = {filters: [...erpnext.sales_trends_filters.filters, {fieldname: "closed", fieldtype: "Check"}]}"#,
            now,
        );
        assert_eq!(f.len(), 7);
        assert_eq!(f[2].options.lines().count(), 6);
        assert_eq!(f[4].default, "2026");
        let f = parse_filters(
            "filters: [...erpnext.get_subcontracting_inward_report_filters()]",
            now,
        );
        assert_eq!(f[1].default, "2026-02-28");
    }

    #[test]
    fn filters_from_script() {
        let script = r#"
            // fieldname: "commented_out", fieldtype: "Data"
            frappe.query_reports["X"] = { filters: [
              { fieldname: "company", label: __("Company"), fieldtype: "Link", options: "Company",
                default: frappe.defaults.get_user_default("Company"), reqd: 1 },
              { fieldname: "from_date", label: __("From"), fieldtype: "Date",
                default: frappe.datetime.add_months(frappe.datetime.get_today(), -1) },
              { fieldname: 'range', label: __("Range, days"), fieldtype: "Select",
                options: [{ value: "a", label: __("A") }, "b", 3], default: "a" },
              { fieldname: "item", fieldtype: "MultiSelectList", options: "Item",
                get_data: function (txt) { return { fieldname: "nested" }; } },
              { fieldname: "fy", fieldtype: "Date", default: erpnext.utils.get_fiscal_year(frappe.datetime.get_today(), true)[1] },
            ]};"#;
        let d = json!({"company": "ACME", "year_start_date": "2026-04-01"});
        let f = parse_filters(
            script,
            Now {
                today: "2026-03-31",
                defaults: d.as_object().unwrap(),
            },
        );
        let names: Vec<_> = f.iter().map(|f| f.fieldname.as_str()).collect();
        assert_eq!(names, ["company", "from_date", "range", "item", "fy"]);
        assert_eq!((f[0].default.as_str(), f[0].reqd), ("ACME", true));
        assert_eq!(f[1].default, "2026-02-28");
        assert_eq!(
            (f[2].options.as_str(), f[2].label.as_str()),
            ("a\nb\n3", "Range, days")
        );
        assert_eq!(f[4].default, "2026-04-01");
    }

    #[test]
    fn broken_scripts_do_not_panic() {
        let d = Doc::new();
        for s in [
            "fieldname",
            "{ fieldname: \"x",
            "{ fieldname: }",
            "{{{{ fieldname: 'é' ",
            "/* fieldname",
        ] {
            parse_filters(
                s,
                Now {
                    today: "",
                    defaults: &d,
                },
            );
        }
    }
}
