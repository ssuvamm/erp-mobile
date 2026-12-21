//! List filters and the query parameters they turn into.

use crate::meta::Meta;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Filter {
    pub field: String,
    pub op: String,
    pub value: Value,
}

impl Filter {
    pub fn new(field: &str, op: &str, value: impl Into<Value>) -> Self {
        Self {
            field: field.into(),
            op: op.into(),
            value: value.into(),
        }
    }

    /// Accepts the shapes Frappe stores: `[doctype, field, op, value, hidden?]`,
    /// `[field, op, value]`, and an object of `field: value` or `field: [op, value]`.
    pub fn parse_all(v: &Value) -> Vec<Filter> {
        match v {
            Value::String(s) => serde_json::from_str::<Value>(s)
                .map(|v| Self::parse_all(&v))
                .unwrap_or_default(),
            Value::Array(rows) => rows.iter().filter_map(Self::parse_row).collect(),
            Value::Object(o) => o
                .iter()
                .map(|(field, v)| match v.as_array().map(Vec::as_slice) {
                    Some([Value::String(op), value]) => Filter::new(field, op, value.clone()),
                    _ => Filter::new(field, "=", v.clone()),
                })
                .collect(),
            _ => Vec::new(),
        }
    }

    fn parse_row(row: &Value) -> Option<Filter> {
        let row = row.as_array()?;
        let rest = if row.len() >= 4 { &row[1..] } else { &row[..] };
        let [field, op, value, ..] = rest else {
            return None;
        };
        Some(Filter::new(field.as_str()?, op.as_str()?, value.clone()))
    }

    /// Short text for a filter chip.
    pub fn describe(&self, meta: &Meta) -> String {
        let label = match self.field.as_str() {
            "name" => "ID",
            "owner" => "Created by",
            "_assign" => "Assigned to",
            "modified" => "Last updated",
            "creation" => "Created",
            "docstatus" => {
                let word = match crate::value::cint(&self.value) {
                    0 => "Draft",
                    1 => "Submitted",
                    _ => "Cancelled",
                };
                return format!(
                    "Document {} {word}",
                    if self.op == "=" {
                        "is"
                    } else {
                        self.op.as_str()
                    }
                );
            }
            f => meta.field(f).map_or(f, |d| d.title()),
        };
        let value = match &self.value {
            Value::Array(items) => items
                .iter()
                .map(crate::value::text)
                .collect::<Vec<_>>()
                .join(", "),
            v => crate::value::text(v).trim_matches('%').to_string(),
        };
        let op = match self.op.as_str() {
            "=" => "is",
            "!=" => "is not",
            "like" => "contains",
            "Between" | "between" => "between",
            o => o,
        };
        format!("{label} {op} {value}")
    }
}

/// A page of a list.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct ListQuery {
    pub doctype: String,
    pub fields: Vec<String>,
    pub filters: Vec<Filter>,
    /// Matched against each of `search_fields`.
    pub search: String,
    pub search_fields: Vec<String>,
    pub sort_field: String,
    pub sort_dir: String,
    pub start: usize,
    pub limit: usize,
}

impl ListQuery {
    fn filter_rows(&self) -> Value {
        json!(
            self.filters
                .iter()
                .map(|f| json!([self.doctype, f.field, f.op, f.value]))
                .collect::<Vec<_>>()
        )
    }

    fn or_filters(&self) -> Option<Value> {
        let text = self.search.trim();
        if text.is_empty() {
            return None;
        }
        // % and _ are wildcards in SQL LIKE. Someone typing them means the character.
        let like = format!(
            "%{}%",
            text.replace('\\', "\\\\")
                .replace('%', "\\%")
                .replace('_', "\\_")
        );
        Some(json!(
            self.search_fields
                .iter()
                .map(|f| json!([self.doctype, f, "like", like]))
                .collect::<Vec<_>>()
        ))
    }

    fn base(&self) -> Vec<(&'static str, String)> {
        let mut out = vec![
            ("doctype", self.doctype.clone()),
            ("filters", self.filter_rows().to_string()),
        ];
        if let Some(or) = self.or_filters() {
            out.push(("or_filters", or.to_string()));
        }
        out
    }

    /// Parameters for `frappe.desk.reportview.get_list`, the method the desk's list uses.
    pub fn list_params(&self) -> Vec<(&'static str, String)> {
        let quoted = |f: &str| format!("`tab{}`.`{f}`", self.doctype);
        let mut out = self.base();
        out.push((
            "fields",
            json!(self.fields.iter().map(|f| quoted(f)).collect::<Vec<_>>()).to_string(),
        ));
        // The name makes the order stable, so pages neither repeat nor skip rows.
        let dir = if self.sort_dir == "asc" {
            "asc"
        } else {
            "desc"
        };
        out.push((
            "order_by",
            format!(
                "{} {dir}, {} {dir}",
                quoted(&self.sort_field),
                quoted("name")
            ),
        ));
        out.push(("start", self.start.to_string()));
        out.push(("page_length", self.limit.to_string()));
        out
    }

    pub fn count_params(&self) -> Vec<(&'static str, String)> {
        let mut out = self.base();
        out.push(("distinct", "false".into()));
        // The desk stops counting at 1001 too: exact counts of big tables are slow.
        out.push(("limit", "1001".into()));
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stored_filter_shapes() {
        let want = vec![Filter::new("status", "=", "Open")];
        for v in [
            json!([["ToDo", "status", "=", "Open", false]]),
            json!([["status", "=", "Open"]]),
            json!({"status": "Open"}),
            json!({"status": ["=", "Open"]}),
            json!("[[\"ToDo\",\"status\",\"=\",\"Open\"]]"),
        ] {
            assert_eq!(Filter::parse_all(&v), want, "{v}");
        }
        assert!(Filter::parse_all(&json!("not json")).is_empty());
    }

    #[test]
    fn list_parameters() {
        let q = ListQuery {
            doctype: "Work Order".into(),
            fields: vec!["name".into()],
            filters: vec![Filter::new("status", "!=", "Stopped")],
            search: "50%_x".into(),
            search_fields: vec!["name".into()],
            sort_field: "modified".into(),
            sort_dir: "desc".into(),
            start: 20,
            limit: 20,
        };
        let p: std::collections::BTreeMap<_, _> = q.list_params().into_iter().collect();
        assert_eq!(p["filters"], r#"[["Work Order","status","!=","Stopped"]]"#);
        assert_eq!(p["fields"], r#"["`tabWork Order`.`name`"]"#);
        assert_eq!(
            p["order_by"],
            "`tabWork Order`.`modified` desc, `tabWork Order`.`name` desc"
        );
        assert_eq!(
            p["or_filters"],
            r#"[["Work Order","name","like","%50\\%\\_x%"]]"#
        );
        assert_eq!(p["start"], "20");
    }
}
