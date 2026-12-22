//! DocType metadata, parsed leniently: Frappe omits nulls and sends flags as 0/1.

use crate::value::{Doc, cint, de_bool, de_int, de_text, de_vec, get_text, truthy};
use serde::{Deserialize, Serialize};
use serde_json::Value;

/// Declares a struct whose fields accept Frappe's loose JSON, grouped by how they are read.
macro_rules! loose {
    ($(#[$doc:meta])* $name:ident { text: $($t:ident),*; flag: $($b:ident),*; int: $($i:ident),*; }) => {
        $(#[$doc])*
        #[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
        #[serde(default)]
        pub struct $name {
            $(#[serde(deserialize_with = "de_text")] pub $t: String,)*
            $(#[serde(deserialize_with = "de_bool")] pub $b: bool,)*
            $(#[serde(deserialize_with = "de_int")] pub $i: i64,)*
        }
    };
}

loose!(DocField {
    text: fieldname, fieldtype, label, options, description, default, depends_on, mandatory_depends_on,
        read_only_depends_on, collapsible_depends_on, fetch_from, link_filters, precision;
    flag: fetch_if_empty, reqd, read_only, hidden, in_list_view, in_standard_filter, collapsible,
        allow_on_submit, set_only_once, no_copy, non_negative, is_virtual, ignore_user_permissions;
    int: permlevel, length;
});

loose!(DocPerm {
    text: role;
    flag: read, write, create, submit, cancel, delete, amend, if_owner;
    int: permlevel;
});

loose!(DocState { text: title, color; flag: ; int: ; });
loose!(PrintFormat { text: name; flag: disabled; int: ; });

impl DocField {
    pub fn is_layout(&self) -> bool {
        matches!(
            self.fieldtype.as_str(),
            "Section Break" | "Column Break" | "Tab Break" | "Fold"
        )
    }
    /// Shows something but holds no value of its own.
    pub fn is_display_only(&self) -> bool {
        self.is_layout()
            || matches!(
                self.fieldtype.as_str(),
                "HTML" | "Button" | "Heading" | "Image"
            )
    }
    pub fn is_table(&self) -> bool {
        matches!(self.fieldtype.as_str(), "Table" | "Table MultiSelect")
    }
    pub fn is_numeric(&self) -> bool {
        matches!(
            self.fieldtype.as_str(),
            "Int" | "Long Int" | "Float" | "Currency" | "Percent" | "Check" | "Rating" | "Duration"
        )
    }
    /// Can be selected in a list query.
    pub fn is_column(&self) -> bool {
        !self.is_display_only()
            && !self.is_table()
            && !self.is_virtual
            && self.fieldtype != "Password"
    }
    pub fn title(&self) -> &str {
        if self.label.is_empty() {
            &self.fieldname
        } else {
            &self.label
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Meta {
    #[serde(deserialize_with = "de_text")]
    pub name: String,
    #[serde(deserialize_with = "de_text")]
    pub module: String,
    #[serde(deserialize_with = "de_text")]
    pub title_field: String,
    #[serde(deserialize_with = "de_text")]
    pub image_field: String,
    #[serde(deserialize_with = "de_text")]
    pub search_fields: String,
    #[serde(deserialize_with = "de_text")]
    pub sort_field: String,
    #[serde(deserialize_with = "de_text")]
    pub sort_order: String,
    #[serde(deserialize_with = "de_text")]
    pub autoname: String,
    #[serde(deserialize_with = "de_text")]
    pub default_print_format: String,
    #[serde(deserialize_with = "de_bool")]
    pub issingle: bool,
    #[serde(deserialize_with = "de_bool")]
    pub istable: bool,
    #[serde(deserialize_with = "de_bool")]
    pub is_submittable: bool,
    #[serde(deserialize_with = "de_bool")]
    pub allow_rename: bool,
    #[serde(deserialize_with = "de_bool")]
    pub is_tree: bool,
    #[serde(deserialize_with = "de_bool")]
    pub show_title_field_in_link: bool,
    #[serde(deserialize_with = "de_vec")]
    pub fields: Vec<DocField>,
    #[serde(deserialize_with = "de_vec")]
    pub permissions: Vec<DocPerm>,
    #[serde(deserialize_with = "de_vec")]
    pub states: Vec<DocState>,
    #[serde(rename = "__print_formats", deserialize_with = "de_vec")]
    pub print_formats: Vec<PrintFormat>,
    #[serde(rename = "__workflow_docs", deserialize_with = "de_vec")]
    pub workflow_docs: Vec<Value>,
    #[serde(rename = "__dashboard")]
    pub dashboard: Value,
}

/// A DocType with the metadata of its child tables, as `getdoctype` returns them.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct MetaBundle {
    pub meta: Meta,
    pub children: Vec<Meta>,
}

impl MetaBundle {
    pub fn from_docs(docs: Vec<Value>) -> Result<Self, serde_json::Error> {
        let mut metas = docs.into_iter().map(serde_json::from_value::<Meta>);
        let meta = metas
            .next()
            .ok_or_else(|| serde::de::Error::custom("no DocType in the answer"))??;
        Ok(Self {
            meta,
            children: metas.collect::<Result<_, _>>()?,
        })
    }
    pub fn child(&self, doctype: &str) -> Option<&Meta> {
        self.children.iter().find(|m| m.name == doctype)
    }
}

impl Meta {
    pub fn field(&self, name: &str) -> Option<&DocField> {
        self.fields.iter().find(|f| f.fieldname == name)
    }

    fn has_column(&self, name: &str) -> bool {
        self.field(name).is_some_and(DocField::is_column)
    }

    /// `(field, direction)` of the default list order.
    pub fn default_sort(&self) -> (String, String) {
        // sort_field may hold several: "posting_date desc, name"
        let first = self.sort_field.split(',').next().unwrap_or("").trim();
        let mut parts = first.split_whitespace();
        let field = parts
            .next()
            .filter(|f| matches!(*f, "name" | "creation") || self.has_column(f));
        let dir = parts.next().unwrap_or(&self.sort_order);
        let dir = if dir.eq_ignore_ascii_case("asc") {
            "asc"
        } else {
            "desc"
        };
        (field.unwrap_or("modified").to_string(), dir.to_string())
    }

    pub fn workflow(&self) -> Option<&Value> {
        self.workflow_docs
            .iter()
            .find(|d| d.get("doctype").and_then(Value::as_str) == Some("Workflow"))
    }

    pub fn workflow_state_field(&self) -> Option<&str> {
        self.workflow()?.get("workflow_state_field")?.as_str()
    }

    pub fn list_columns(&self) -> Vec<&DocField> {
        self.fields
            .iter()
            .filter(|f| f.in_list_view && f.is_column() && !f.hidden && f.permlevel == 0)
            .filter(|f| f.fieldname != self.title_field)
            .collect()
    }

    /// Fields to ask for in a list query.
    pub fn list_query_fields(&self) -> Vec<String> {
        let always = [
            "name",
            "owner",
            "modified",
            "docstatus",
            "_assign",
            "_comment_count",
        ];
        let listed = self.list_columns();
        let wanted = [self.title_field.as_str(), self.image_field.as_str()]
            .into_iter()
            .chain(listed.iter().map(|f| f.fieldname.as_str()))
            .chain(["status", "enabled", "disabled", "currency"])
            .chain(self.workflow_state_field())
            .filter(|f| self.has_column(f));
        let mut out: Vec<String> = Vec::new();
        for f in always.into_iter().chain(wanted) {
            if !out.iter().any(|x| x == f) {
                out.push(f.to_string());
            }
        }
        out
    }

    pub fn standard_filters(&self) -> Vec<&DocField> {
        self.fields
            .iter()
            .filter(|f| f.in_standard_filter && f.is_column() && f.permlevel == 0)
            .collect()
    }

    /// Fields the search box looks in.
    pub fn search_columns(&self) -> Vec<String> {
        let mut out = vec!["name".to_string()];
        for f in self
            .search_fields
            .split(',')
            .map(str::trim)
            .chain([self.title_field.as_str()])
        {
            let searchable = self.field(f).is_some_and(|d| {
                d.is_column() && !d.is_numeric() && !d.fieldtype.starts_with("Date")
            });
            if searchable && !out.iter().any(|x| x == f) {
                out.push(f.to_string());
            }
        }
        out
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Section {
    pub head: Option<DocField>,
    pub fields: Vec<DocField>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Tab {
    pub head: Option<DocField>,
    pub sections: Vec<Section>,
}

/// Tabs and sections in order. Column breaks disappear: a phone shows one column.
pub fn layout(meta: &Meta) -> Vec<Tab> {
    let section = |head: Option<&DocField>| Section {
        head: head.cloned(),
        fields: Vec::new(),
    };
    let tab = |head: Option<&DocField>| Tab {
        head: head.cloned(),
        sections: vec![section(None)],
    };
    let mut tabs = vec![];
    let mut current = tab(None);
    for f in &meta.fields {
        match f.fieldtype.as_str() {
            "Tab Break" => tabs.push(std::mem::replace(&mut current, tab(Some(f)))),
            "Section Break" => current.sections.push(section(Some(f))),
            "Column Break" | "Fold" => {}
            _ => {
                if let Some(s) = current.sections.last_mut() {
                    s.fields.push(f.clone());
                }
            }
        }
    }
    tabs.push(current);
    for t in &mut tabs {
        t.sections.retain(|s| !s.fields.is_empty());
    }
    tabs.retain(|t| !t.sections.is_empty());
    tabs
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Tone {
    Gray,
    Blue,
    Green,
    Orange,
    Red,
    Yellow,
    Purple,
}

impl Tone {
    pub fn class(self) -> &'static str {
        match self {
            Tone::Gray => "gray",
            Tone::Blue => "blue",
            Tone::Green => "green",
            Tone::Orange => "orange",
            Tone::Red => "red",
            Tone::Yellow => "yellow",
            Tone::Purple => "purple",
        }
    }

    pub fn from_color(c: &str) -> Tone {
        match c.to_ascii_lowercase().as_str() {
            "green" => Tone::Green,
            "blue" | "light blue" | "cyan" => Tone::Blue,
            "orange" => Tone::Orange,
            "red" | "pink" => Tone::Red,
            "yellow" => Tone::Yellow,
            "purple" => Tone::Purple,
            _ => Tone::Gray,
        }
    }
}

/// Status pill of a document. The desk keeps many of these colours in per-DocType JavaScript that
/// an app cannot run, so known status words are mapped here and DocType States override them.
pub fn indicator(meta: &Meta, doc: &Doc) -> Option<(String, Tone)> {
    let docstatus = doc.get("docstatus").map_or(0, cint);
    let state_field = meta.workflow_state_field();
    if meta.is_submittable && docstatus == 2 {
        return Some(("Cancelled".into(), Tone::Red));
    }
    // Job Card is worked on while it is a draft, so its status says more than "Draft".
    if meta.is_submittable && docstatus == 0 && state_field.is_none() && meta.name != "Job Card" {
        // The desk paints drafts red. Here red is kept for things that need attention.
        return Some(("Draft".into(), Tone::Gray));
    }
    let status = [state_field.unwrap_or(""), "status"]
        .map(|f| get_text(doc, f))
        .into_iter()
        .find(|s| !s.is_empty());
    if let Some(s) = status {
        let own = meta
            .states
            .iter()
            .find(|x| x.title == s)
            .map(|x| Tone::from_color(&x.color));
        let tone = own.unwrap_or_else(|| status_tone(&s));
        return Some((s, tone));
    }
    if meta.is_submittable && docstatus == 1 {
        return Some(("Submitted".into(), Tone::Blue));
    }
    let off = Some(("Disabled".to_string(), Tone::Gray));
    match (doc.get("enabled"), doc.get("disabled")) {
        (Some(on), _) if truthy(on) => Some(("Enabled".into(), Tone::Blue)),
        (Some(_), _) => off,
        (_, Some(d)) if truthy(d) => off,
        _ => None,
    }
}

fn status_tone(s: &str) -> Tone {
    match s {
        "Completed" | "Paid" | "Closed" | "Approved" | "Accepted" | "Active" | "Delivered"
        | "Present" | "Success" | "Received" | "Won" | "Converted" | "Transferred"
        | "Manufactured" | "Issued" | "Ordered" => Tone::Green,
        "In Process"
        | "Work In Progress"
        | "Partially Ordered"
        | "Partially Received"
        | "Partly Paid"
        | "Pending"
        | "Unpaid"
        | "To Deliver and Bill"
        | "To Receive and Bill"
        | "To Bill"
        | "To Deliver"
        | "To Receive"
        | "Pending Review"
        | "On Hold"
        | "Open"
        | "Half Day"
        | "Partially Delivered"
        | "Submitted"
        | "Stock Partially Reserved" => Tone::Orange,
        "Overdue" | "Rejected" | "Stopped" | "Not Started" | "Cancelled" | "Expired" | "Lost"
        | "Absent" | "Failed" | "Error" => Tone::Red,
        "Partially Transferred" => Tone::Yellow,
        "Material Transferred"
        | "Replied"
        | "Return"
        | "Credit Note Issued"
        | "Debit Note Issued"
        | "Stock Reserved"
        | "Working"
        | "Enabled" => Tone::Blue,
        _ => Tone::Gray,
    }
}
