//! What the desk loads at start: who the user is, what they may see, and their navigation.
//!
//! Frappe has no JSON endpoint for this. The desk page carries it as `frappe.boot = {…}`, so that
//! is read from the page. v16 sends sidebars per module, v15 a flat list of workspaces.

use crate::error::{ApiError, ErrorKind, Result};
use crate::filters::Filter;
use crate::format::Formats;
use crate::value::{cint, get_text, text};
use crate::{Doc, route::Route};
use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Boot {
    pub user: String,
    pub full_name: String,
    pub user_image: String,
    pub roles: Vec<String>,
    pub can_read: Vec<String>,
    pub can_create: Vec<String>,
    pub can_write: Vec<String>,
    pub can_submit: Vec<String>,
    pub can_cancel: Vec<String>,
    pub can_delete: Vec<String>,
    pub can_print: Vec<String>,
    pub can_export: Vec<String>,
    pub singles: Vec<String>,
    pub link_title_doctypes: Vec<String>,
    /// User and system defaults, such as `company`.
    pub defaults: Doc,
    pub formats: Formats,
    pub time_zone: String,
    pub spaces: Vec<Space>,
    /// Titles of the apps that own spaces, in the order the desk lists them.
    pub apps: Vec<AppInfo>,
    /// Installed apps and their versions.
    pub versions: std::collections::BTreeMap<String, String>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct AppInfo {
    pub name: String,
    pub title: String,
}

/// One entry of the desk's app rail: a module with its sidebar.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Space {
    pub name: String,
    pub label: String,
    pub icon: String,
    pub app: String,
    /// On its app's rail. The desk leaves the rest off, and so should a home screen.
    pub docked: bool,
    pub items: Vec<SpaceItem>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SpaceItem {
    pub label: String,
    #[serde(default)]
    pub icon: String,
    /// `None` for a heading.
    pub target: Option<Target>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum Target {
    Screen(Route),
    /// Something only the desk can show, opened in the browser.
    Web(String),
}

impl Target {
    pub fn new(link_type: &str, link_to: &str, url: &str, filters: &Value) -> Option<Target> {
        let to = link_to.to_string();
        Some(match link_type {
            _ if !url.is_empty() && (link_type == "URL" || to.is_empty()) => {
                Target::Web(url.to_string())
            }
            _ if to.is_empty() => return None,
            "DocType" => Target::Screen(Route::List {
                doctype: to,
                filters: Filter::parse_all(filters),
            }),
            "Report" => Target::Screen(Route::Report(to)),
            "Workspace" => Target::Screen(Route::Workspace(to)),
            "Dashboard" => Target::Screen(Route::Dashboard(to)),
            "Page" => Target::Web(format!("/desk/{to}")),
            _ => return None,
        })
    }
}

/// The boot object and CSRF token inside a desk page.
pub fn extract(html: &str) -> Result<(Value, String)> {
    let missing = || {
        ApiError::new(
            ErrorKind::Server,
            "This address answered, but not like an ERPNext desk. Check the site address and that your user has desk access.",
        )
    };
    let start = html.find("frappe.boot = ").ok_or_else(missing)? + "frappe.boot = ".len();
    let mut stream = serde_json::Deserializer::from_str(&html[start..]).into_iter::<Value>();
    let boot = stream
        .next()
        .ok_or_else(missing)?
        .map_err(|e| ApiError::parse("start-up data", e))?;
    let csrf = html
        .split_once("frappe.csrf_token = \"")
        .and_then(|(_, rest)| rest.split_once('"'))
        .map(|(t, _)| t.to_string())
        .filter(|t| t != "None")
        .unwrap_or_default();
    Ok((boot, csrf))
}

fn strings(v: Option<&Value>) -> Vec<String> {
    let list = v.and_then(Value::as_array).map_or(&[][..], Vec::as_slice);
    list.iter()
        .filter_map(Value::as_str)
        .map(String::from)
        .collect()
}

fn str_at(v: &Value, key: &str) -> String {
    v.get(key).map(text).unwrap_or_default()
}

impl Boot {
    pub fn from_value(b: &Value) -> Result<Boot> {
        let empty = Value::Null;
        let user = b.get("user").unwrap_or(&empty);
        let name = str_at(user, "name");
        if name.is_empty() || name == "Guest" {
            return Err(ApiError::new(
                ErrorKind::AuthExpired,
                "Your sign-in has expired. Please sign in again.",
            ));
        }
        let info = b
            .pointer("/user_info")
            .and_then(|i| i.get(&name))
            .unwrap_or(&empty);
        let list = |k: &str| strings(user.get(k));

        let mut defaults = b
            .get("sysdefaults")
            .and_then(Value::as_object)
            .cloned()
            .unwrap_or_default();
        if let Some(own) = user.get("defaults").and_then(Value::as_object) {
            for (k, v) in own {
                // A user with several permitted values gets a list. None of them is "the" default.
                if !v.is_array() && !v.is_null() {
                    defaults.insert(k.clone(), v.clone());
                }
            }
        }
        // The desk starts its reports in the year that today falls in: [name, first day, last day].
        if let Some(year) = b.get("current_fiscal_year").and_then(Value::as_array) {
            for (k, v) in ["fiscal_year", "year_start_date", "year_end_date"]
                .into_iter()
                .zip(year)
            {
                if v.is_string() {
                    defaults.insert(k.into(), v.clone());
                }
            }
        }
        // Translations and settings blobs do not belong in a cache entry read at every start.
        defaults.retain(|_, v| !v.is_object() && !v.is_array() && text(v).len() < 200);

        let mut full_name = str_at(info, "fullname");
        if full_name.is_empty() {
            full_name = format!(
                "{} {}",
                str_at(user, "first_name"),
                str_at(user, "last_name")
            )
            .trim()
            .to_string();
        }
        let versions = b.get("versions").and_then(Value::as_object);
        Ok(Boot {
            full_name: if full_name.is_empty() {
                name.clone()
            } else {
                full_name
            },
            user_image: str_at(info, "image"),
            user: name,
            roles: list("roles"),
            can_read: list("can_read"),
            can_create: list("can_create"),
            can_write: list("can_write"),
            can_submit: list("can_submit"),
            can_cancel: list("can_cancel"),
            can_delete: list("can_delete"),
            can_print: list("can_print"),
            can_export: list("can_export"),
            singles: strings(b.get("single_types")),
            link_title_doctypes: strings(b.get("link_title_doctypes")),
            formats: formats(b, &defaults),
            time_zone: get_text(&defaults, "time_zone"),
            defaults,
            spaces: spaces(b),
            apps: apps(b),
            versions: versions
                .map(|v| v.iter().map(|(k, v)| (k.clone(), text(v))).collect())
                .unwrap_or_default(),
        })
    }

    pub fn has_app(&self, app: &str) -> bool {
        self.versions.contains_key(app)
    }

    pub fn workspaces(&self) -> Vec<String> {
        let items = self.spaces.iter().flat_map(|s| &s.items);
        let mut out: Vec<String> = items
            .filter_map(|i| match &i.target {
                Some(Target::Screen(Route::Workspace(w))) => Some(w.clone()),
                _ => None,
            })
            .collect();
        out.dedup();
        out
    }
}

fn formats(b: &Value, defaults: &Doc) -> Formats {
    let mut f = Formats::default();
    let or = |key: &str, current: String| {
        Some(get_text(defaults, key))
            .filter(|s| !s.is_empty())
            .unwrap_or(current)
    };
    f.number = or("number_format", f.number);
    f.date = or("date_format", f.date);
    f.currency = or("currency", f.currency);
    let places = |key: &str, current: usize| {
        defaults
            .get(key)
            .filter(|v| !text(v).is_empty())
            .map_or(current, |v| {
                usize::try_from(cint(v)).unwrap_or(current).min(9)
            })
    };
    f.float_precision = places("float_precision", f.float_precision);
    f.currency_precision = places("currency_precision", f.currency_precision);
    let docs = b
        .get("docs")
        .and_then(Value::as_array)
        .map_or(&[][..], Vec::as_slice);
    for d in docs
        .iter()
        .filter(|d| str_at(d, "doctype").trim_start_matches(':') == "Currency")
    {
        let symbol = str_at(d, "symbol");
        if !symbol.is_empty() {
            f.symbols.insert(str_at(d, "name"), symbol);
        }
    }
    f
}

fn apps(b: &Value) -> Vec<AppInfo> {
    let mut rows: Vec<&Value> = b
        .get("app_data")
        .and_then(Value::as_array)
        .map(|a| a.iter().collect())
        .unwrap_or_default();
    // The apps screen sorts by the order each app declares. The framework declares the last place.
    rows.sort_by_key(|a| a.get("sequence_id").map_or(100, cint));
    rows.iter()
        .map(|a| AppInfo {
            name: str_at(a, "app_name"),
            title: str_at(a, "app_title"),
        })
        .collect()
}

fn spaces(b: &Value) -> Vec<Space> {
    if let Some(sidebars) = b
        .get("module_sidebars")
        .and_then(Value::as_object)
        .filter(|s| !s.is_empty())
    {
        return v16_spaces(b, sidebars);
    }
    let pages = b
        .get("allowed_workspaces")
        .and_then(Value::as_array)
        .map_or(&[][..], Vec::as_slice);
    pages
        .iter()
        .filter(|p| cint(p.get("is_hidden").unwrap_or(&Value::Null)) == 0)
        .map(|p| {
            let (name, label) = (str_at(p, "name"), str_at(p, "title"));
            Space {
                docked: true,
                items: vec![SpaceItem {
                    label: label.clone(),
                    icon: str_at(p, "icon"),
                    target: Target::new("Workspace", &name, "", &Value::Null),
                }],
                icon: str_at(p, "icon"),
                app: str_at(p, "app"),
                name,
                label,
            }
        })
        .collect()
}

fn v16_spaces(b: &Value, sidebars: &Doc) -> Vec<Space> {
    // Each app lists its rail in order. Sidebars no rail mentions follow after it.
    let mut order: Vec<String> = Vec::new();
    for app in b
        .get("app_data")
        .and_then(Value::as_array)
        .map_or(&[][..], Vec::as_slice)
    {
        for entry in app
            .get("dock")
            .and_then(Value::as_array)
            .map_or(&[][..], Vec::as_slice)
        {
            let keys = ["link_to", "sidebar", "module", "name"].map(|k| str_at(entry, k));
            if let Some(k) = keys
                .into_iter()
                .find(|k| sidebars.contains_key(k))
                .filter(|k| !order.contains(k))
            {
                order.push(k);
            }
        }
    }
    let docked = order.len();
    order.extend(
        sidebars
            .keys()
            .filter(|k| !order.contains(k))
            .cloned()
            .collect::<Vec<_>>(),
    );

    order
        .iter()
        .enumerate()
        .filter_map(|(at, key)| {
            let s = sidebars.get(key)?;
            let rows = s.get("items").and_then(Value::as_array)?;
            let items: Vec<SpaceItem> = rows
                .iter()
                .filter(|i| cint(i.get("hidden").unwrap_or(&Value::Null)) == 0)
                .filter_map(|i| {
                    let label = str_at(i, "label");
                    let filters = i.get("filters").unwrap_or(&Value::Null);
                    let target = Target::new(
                        &str_at(i, "link_type"),
                        &str_at(i, "link_to"),
                        &str_at(i, "url"),
                        filters,
                    );
                    let heading = str_at(i, "type") == "Section Break" && !label.is_empty();
                    (target.is_some() || heading).then(|| SpaceItem {
                        label,
                        icon: str_at(i, "icon"),
                        target,
                    })
                })
                .collect();
            let useful = items.iter().any(|i| i.target.is_some());
            useful.then(|| Space {
                name: key.clone(),
                label: Some(str_at(s, "label"))
                    .filter(|l| !l.is_empty())
                    .unwrap_or_else(|| key.clone()),
                icon: str_at(s, "header_icon"),
                app: str_at(s, "app"),
                docked: at < docked,
                items,
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn page(boot: &Value) -> String {
        format!(
            "<html><script>\nfrappe.boot = {boot};\nfrappe._messages = frappe.boot[\"__messages\"];\nfrappe.csrf_token = \"tok\";</script>"
        )
    }

    #[test]
    fn v16_page() {
        let b = json!({
            "user": {"name": "a@b.c", "roles": ["Stock User"], "can_read": ["Item"], "defaults": {"company": "ACME", "warehouse": ["A", "B"]}},
            "user_info": {"a@b.c": {"fullname": "A B"}},
            "current_fiscal_year": ["2026", "2026-01-01", "2026-12-31"],
            "sysdefaults": {"number_format": "#,###.##", "currency": "USD", "float_precision": "2", "time_zone": "Asia/Kolkata"},
            "versions": {"erpnext": "16.64.0"},
            "docs": [{"doctype": ":Currency", "name": "USD", "symbol": "$"}],
            "app_data": [{"app_name": "frappe", "app_title": "Framework", "sequence_id": 1000}, {"app_name": "erpnext", "app_title": "ERPNext", "dock": [{"link_to": "Stock"}]}],
            "module_sidebars": {
                "Assets": {"label": "Assets", "items": [{"type": "Link", "label": "Asset", "link_type": "DocType", "link_to": "Asset"}]},
                "Empty": {"label": "Empty", "items": [{"type": "Section Break", "label": "x"}]},
                "Stock": {"label": "Stock", "header_icon": "box", "app": "erpnext", "items": [
                    {"type": "Link", "label": "Home", "link_type": "Workspace", "link_to": "Stock"},
                    {"type": "Section Break", "label": "Reports"},
                    {"type": "Spacer"},
                    {"type": "Link", "label": "Low", "link_type": "DocType", "link_to": "Bin", "filters": "[[\"Bin\",\"actual_qty\",\"<\",5]]"},
                    {"type": "Link", "label": "Docs", "link_type": "URL", "url": "https://x"}
                ]}
            }
        });
        let (v, csrf) = extract(&page(&b)).unwrap();
        let boot = Boot::from_value(&v).unwrap();
        assert_eq!(csrf, "tok");
        assert_eq!(
            boot.spaces
                .iter()
                .map(|s| s.name.as_str())
                .collect::<Vec<_>>(),
            ["Stock", "Assets"]
        );
        assert_eq!(boot.spaces[0].items.len(), 4);
        assert_eq!(boot.workspaces(), ["Stock"]);
        assert_eq!(
            (boot.spaces[0].docked, boot.spaces[1].docked),
            (true, false)
        );
        assert_eq!(
            boot.apps
                .iter()
                .map(|a| a.title.as_str())
                .collect::<Vec<_>>(),
            ["ERPNext", "Framework"]
        );
        assert_eq!(
            (boot.full_name.as_str(), boot.formats.float_precision),
            ("A B", 2)
        );
        assert_eq!(get_text(&boot.defaults, "company"), "ACME");
        assert_eq!(get_text(&boot.defaults, "fiscal_year"), "2026");
        assert!(!boot.defaults.contains_key("warehouse"));
        assert_eq!(boot.formats.currency(5.0, ""), "$ 5.00");
    }

    #[test]
    fn v15_page_and_bad_pages() {
        let b = json!({"user": {"name": "a@b.c"}, "allowed_workspaces": [{"name": "Stock", "title": "Stock"}, {"name": "H", "is_hidden": 1}]});
        let (v, _) = extract(&page(&b)).unwrap();
        assert_eq!(Boot::from_value(&v).unwrap().workspaces(), ["Stock"]);
        assert!(extract("<html>Welcome to nginx</html>").is_err());
        assert_eq!(
            Boot::from_value(&json!({"user": {"name": "Guest"}}))
                .unwrap_err()
                .kind,
            ErrorKind::AuthExpired
        );
    }
}
