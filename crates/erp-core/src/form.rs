//! Form behaviour that the desk keeps in JavaScript: which fields show, which are required or
//! locked, defaults, and what is still missing before saving.

use crate::boot::Boot;
use crate::expr::{Scope, evaluate};
use crate::meta::{DocField, Meta, MetaBundle};
use crate::value::{Doc, cint, get_text, text, truthy};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

/// What the user may do with one document, from `docinfo.permissions`.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct Rights {
    pub write: bool,
    pub create: bool,
    pub submit: bool,
    pub cancel: bool,
    pub delete: bool,
    pub amend: bool,
    pub print: bool,
    pub share: bool,
}

impl Rights {
    pub fn from_value(v: &Value) -> Self {
        let on = |k: &str| v.get(k).is_some_and(truthy);
        Self {
            write: on("write"),
            create: on("create"),
            submit: on("submit"),
            cancel: on("cancel"),
            delete: on("delete"),
            amend: on("amend"),
            print: on("print"),
            share: on("share"),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FieldState {
    pub visible: bool,
    pub required: bool,
    pub read_only: bool,
}

/// Everything about the open document that decides how its fields behave.
#[derive(Clone, Copy)]
pub struct Context<'a> {
    pub boot: &'a Boot,
    /// Metadata of the document's own DocType. Child rows take their permissions from it.
    pub meta: &'a Meta,
    pub rights: Rights,
    pub today: &'a str,
}

impl Context<'_> {
    fn level_ok(&self, level: i64, write: bool) -> bool {
        if level == 0 || self.boot.user == "Administrator" {
            return true;
        }
        self.meta
            .permissions
            .iter()
            .filter(|p| p.permlevel == level && self.boot.roles.contains(&p.role))
            .any(|p| if write { p.write } else { p.read })
    }

    /// `parent` is set when `doc` is a row of a child table.
    pub fn state(&self, df: &DocField, doc: &Doc, parent: Option<&Doc>) -> FieldState {
        let scope = Scope {
            doc: Some(doc),
            parent,
            roles: &self.boot.roles,
            user: &self.boot.user,
            today: self.today,
        };
        // A rule this app cannot evaluate shows the field and leaves the check to the server:
        // hiding it could keep someone from entering what the server asks for.
        let rule = |src: &str, fallback: bool| {
            if src.is_empty() {
                fallback
            } else {
                evaluate(src, scope).unwrap_or(fallback)
            }
        };

        let visible =
            !df.hidden && self.level_ok(df.permlevel, false) && rule(&df.depends_on, true);
        let top = parent.unwrap_or(doc);
        let docstatus = top.get("docstatus").map_or(0, cint);
        let is_new = is_new(top);
        let locked = match docstatus {
            0 => false,
            1 => !df.allow_on_submit,
            _ => true,
        };
        let allowed = if is_new {
            self.rights.create
        } else {
            self.rights.write
        };
        let read_only = df.read_only
            || df.is_virtual
            || df.fieldtype == "Read Only"
            || locked
            || !allowed
            || !self.level_ok(df.permlevel, true)
            || (df.set_only_once && !is_new && doc.get(&df.fieldname).is_some_and(truthy))
            || rule(&df.read_only_depends_on, false);
        FieldState {
            visible,
            required: visible && !read_only && (df.reqd || rule(&df.mandatory_depends_on, false)),
            read_only,
        }
    }

    /// Whether a tab or section heading allows its fields to show.
    pub fn section_visible(&self, head: Option<&DocField>, doc: &Doc) -> bool {
        head.is_none_or(|h| self.state(h, doc, None).visible)
    }

    /// Names of required fields that are still empty, ready for a message.
    pub fn missing(&self, bundle: &MetaBundle, doc: &Doc) -> Vec<String> {
        let mut out = Vec::new();
        for df in &bundle.meta.fields {
            let st = self.state(df, doc, None);
            if st.required && is_empty(df, doc.get(&df.fieldname)) {
                out.push(df.title().to_string());
            }
            if !st.visible || !df.is_table() {
                continue;
            }
            let Some(child) = bundle.child(&df.options) else {
                continue;
            };
            for (i, row) in rows(doc, &df.fieldname).enumerate() {
                for c in &child.fields {
                    if self.state(c, row, Some(doc)).required && is_empty(c, row.get(&c.fieldname))
                    {
                        out.push(format!("{} row {}: {}", df.title(), i + 1, c.title()));
                    }
                }
            }
        }
        out
    }
}

pub fn is_new(doc: &Doc) -> bool {
    doc.get("__islocal").is_some_and(truthy)
}

fn is_empty(df: &DocField, v: Option<&Value>) -> bool {
    match v {
        None | Some(Value::Null) => true,
        Some(Value::Array(a)) => a.is_empty(),
        // The desk accepts 0 in a required number.
        Some(v) if df.is_numeric() => text(v).is_empty(),
        Some(v) => crate::html::strip_html(&text(v)).is_empty() && !text(v).contains("<img"),
    }
}

pub fn rows<'a>(doc: &'a Doc, table: &str) -> impl Iterator<Item = &'a Doc> {
    doc.get(table)
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .filter_map(Value::as_object)
}

fn default_value(df: &DocField, boot: &Boot, now: &str) -> Option<Value> {
    let user_default = |key: &str| boot.defaults.get(key).filter(|v| truthy(v)).cloned();
    let d = df.default.trim();
    let v = match (d, df.fieldtype.as_str()) {
        ("", "Link") => user_default(&df.fieldname).or_else(|| match df.options.as_str() {
            "Company" => user_default("company"),
            "Currency" => user_default("currency"),
            _ => None,
        }),
        // A required choice with no blank option starts on its first one, as in the desk.
        ("", "Select") => df
            .options
            .lines()
            .next()
            .map(str::trim)
            .filter(|o| !o.is_empty())
            .map(|o| json!(o)),
        ("", "Check") => Some(json!(0)),
        ("", _) => None,
        ("Today" | "today" | "now" | "Now", "Date") => Some(json!(now.get(..10)?)),
        ("Now" | "now" | "Today", "Datetime") => Some(json!(now)),
        ("Now" | "now", "Time") => Some(json!(now.get(11..)?)),
        ("__user" | "user", _) => Some(json!(boot.user)),
        (_, _) if d.starts_with(':') => user_default(&d[1..].to_lowercase().replace(' ', "_")),
        (_, _) if df.is_numeric() => Some(crate::value::number(d.parse().ok()?)),
        _ => Some(json!(d)),
    };
    v.filter(|v| !v.is_null())
}

/// An unsaved document with its defaults filled in.
pub fn new_doc(meta: &Meta, boot: &Boot, now: &str, local_name: &str) -> Doc {
    let mut doc = Doc::new();
    doc.insert("doctype".into(), json!(meta.name));
    doc.insert("name".into(), json!(local_name));
    doc.insert("__islocal".into(), json!(1));
    doc.insert("docstatus".into(), json!(0));
    for df in meta.fields.iter().filter(|f| !f.is_display_only()) {
        if df.is_table() {
            doc.insert(df.fieldname.clone(), json!([]));
        } else if let Some(v) = default_value(df, boot, now) {
            doc.insert(df.fieldname.clone(), v);
        }
    }
    doc
}

/// Append a row to a child table and return its position.
pub fn add_row(doc: &mut Doc, table: &DocField, mut row: Doc) -> usize {
    let parent = get_text(doc, "name");
    let doctype = get_text(doc, "doctype");
    let list = doc
        .entry(table.fieldname.clone())
        .or_insert_with(|| json!([]));
    if !list.is_array() {
        *list = json!([]);
    }
    let Some(list) = list.as_array_mut() else {
        return 0;
    };
    row.insert("doctype".into(), json!(table.options));
    row.insert("parent".into(), json!(parent));
    row.insert("parenttype".into(), json!(doctype));
    row.insert("parentfield".into(), json!(table.fieldname));
    list.push(Value::Object(row));
    renumber(list);
    list.len() - 1
}

pub fn renumber(rows: &mut [Value]) {
    for (i, r) in rows.iter_mut().enumerate() {
        if let Some(o) = r.as_object_mut() {
            o.insert("idx".into(), json!(i + 1));
        }
    }
}

/// Fields filled from the document chosen in `link`: `(target field, source field, only if empty)`.
pub fn fetches<'a>(meta: &'a Meta, link: &str) -> Vec<(&'a str, &'a str, bool)> {
    meta.fields
        .iter()
        .filter_map(|f| {
            let (from, source) = f.fetch_from.split_once('.')?;
            (from == link).then_some((f.fieldname.as_str(), source, f.fetch_if_empty))
        })
        .collect()
}

/// Copy of a document as a new unsaved one. `amended_from` is set when amending a cancelled one.
pub fn copy_doc(bundle: &MetaBundle, source: &Doc, local_name: &str, amend: bool) -> Doc {
    const OWN: [&str; 14] = [
        "name",
        "creation",
        "modified",
        "modified_by",
        "owner",
        "idx",
        "parent",
        "_assign",
        "_comments",
        "_liked_by",
        "_user_tags",
        "_seen",
        "amended_from",
        "workflow_state",
    ];
    let clean = |meta: Option<&Meta>, d: &Doc| -> Doc {
        d.iter()
            .filter(|(k, _)| !OWN.contains(&k.as_str()) && !k.starts_with("__"))
            // Amending keeps "no copy" values, duplicating does not.
            .filter(|(k, _)| amend || !meta.and_then(|m| m.field(k)).is_some_and(|f| f.no_copy))
            .map(|(k, v)| (k.clone(), v.clone()))
            .collect()
    };
    let mut doc = clean(Some(&bundle.meta), source);
    for df in bundle.meta.fields.iter().filter(|f| f.is_table()) {
        if !doc.contains_key(&df.fieldname) {
            continue;
        }
        let child = bundle.child(&df.options);
        let mut list: Vec<Value> = rows(source, &df.fieldname)
            .map(|r| {
                let mut row = clean(child, r);
                row.insert("docstatus".into(), json!(0));
                Value::Object(row)
            })
            .collect();
        renumber(&mut list);
        doc.insert(df.fieldname.clone(), Value::Array(list));
    }
    doc.insert("name".into(), json!(local_name));
    doc.insert("__islocal".into(), json!(1));
    doc.insert("docstatus".into(), json!(0));
    if amend {
        doc.insert("amended_from".into(), json!(get_text(source, "name")));
    }
    doc
}

/// Document ready to send: rows made on the phone are marked as new.
pub fn for_save(doc: &Doc) -> Doc {
    let mut out = doc.clone();
    for (_, v) in out.iter_mut() {
        let Some(list) = v.as_array_mut() else {
            continue;
        };
        for (i, row) in list.iter_mut().enumerate() {
            let Some(row) = row
                .as_object_mut()
                .filter(|r| r.contains_key("parentfield") || r.contains_key("doctype"))
            else {
                continue;
            };
            if get_text(row, "name").is_empty() {
                let dt = crate::route::slug(&get_text(row, "doctype"));
                row.insert("name".into(), json!(format!("new-{dt}-{}", i + 1)));
                row.insert("__islocal".into(), json!(1));
            }
        }
    }
    out
}
