//! Screens of the app, their addresses, and links from the ERPNext desk.

use crate::filters::Filter;
use percent_encoding::{AsciiSet, NON_ALPHANUMERIC, percent_decode_str, utf8_percent_encode};
use serde::{Deserialize, Serialize};

const SEGMENT: &AsciiSet = &NON_ALPHANUMERIC
    .remove(b'-')
    .remove(b'_')
    .remove(b'.')
    .remove(b'~');

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub enum Route {
    Home,
    Search,
    Notifications,
    Profile,
    Space(String),
    Workspace(String),
    List {
        doctype: String,
        filters: Vec<Filter>,
    },
    Form {
        doctype: String,
        name: String,
    },
    New {
        doctype: String,
    },
    Report(String),
    Dashboard(String),
    /// A hand-made screen: "jobs", "scan", "stock", "approvals", "hr".
    Tool(String),
    Queue,
}

fn enc(s: &str) -> String {
    utf8_percent_encode(s, SEGMENT).to_string()
}

fn dec(s: &str) -> String {
    percent_decode_str(s).decode_utf8_lossy().into_owned()
}

/// "Work Order" -> "work-order", as the desk writes DocTypes in links.
pub fn slug(name: &str) -> String {
    name.to_lowercase().replace(' ', "-")
}

impl Route {
    /// Address inside the app, kept in the URL fragment.
    pub fn to_hash(&self) -> String {
        match self {
            Route::Home => "#/".into(),
            Route::Search => "#/search".into(),
            Route::Notifications => "#/notifications".into(),
            Route::Profile => "#/profile".into(),
            Route::Queue => "#/queue".into(),
            Route::Space(s) => format!("#/space/{}", enc(s)),
            Route::Workspace(s) => format!("#/workspace/{}", enc(s)),
            Route::List { doctype, filters } if filters.is_empty() => {
                format!("#/list/{}", enc(doctype))
            }
            Route::List { doctype, filters } => {
                let f = serde_json::to_string(filters).unwrap_or_default();
                format!("#/list/{}/{}", enc(doctype), enc(&f))
            }
            Route::Form { doctype, name } => format!("#/form/{}/{}", enc(doctype), enc(name)),
            Route::New { doctype } => format!("#/new/{}", enc(doctype)),
            Route::Report(r) => format!("#/report/{}", enc(r)),
            Route::Dashboard(d) => format!("#/dashboard/{}", enc(d)),
            Route::Tool(t) => format!("#/tool/{}", enc(t)),
        }
    }

    pub fn from_hash(hash: &str) -> Route {
        let parts: Vec<String> = hash
            .trim_start_matches('#')
            .split('/')
            .filter(|p| !p.is_empty())
            .map(dec)
            .collect();
        let arg = |i: usize| parts.get(i).cloned();
        let parsed = match (parts.first().map(String::as_str), arg(1)) {
            (Some("search"), _) => Some(Route::Search),
            (Some("notifications"), _) => Some(Route::Notifications),
            (Some("profile"), _) => Some(Route::Profile),
            (Some("queue"), _) => Some(Route::Queue),
            (Some("space"), Some(s)) => Some(Route::Space(s)),
            (Some("workspace"), Some(s)) => Some(Route::Workspace(s)),
            (Some("list"), Some(doctype)) => {
                let filters = arg(2)
                    .and_then(|f| serde_json::from_str(&f).ok())
                    .unwrap_or_default();
                Some(Route::List { doctype, filters })
            }
            (Some("form"), Some(doctype)) => arg(2).map(|name| Route::Form { doctype, name }),
            (Some("new"), Some(doctype)) => Some(Route::New { doctype }),
            (Some("report"), Some(r)) => Some(Route::Report(r)),
            (Some("dashboard"), Some(d)) => Some(Route::Dashboard(d)),
            (Some("tool"), Some(t)) => Some(Route::Tool(t)),
            _ => None,
        };
        parsed.unwrap_or(Route::Home)
    }

    /// Turn a desk link into a screen. `None` when it belongs to another site or is not a desk link.
    /// `doctypes` and `workspaces` are what this user can see; slugs cannot be reversed without them.
    pub fn from_desk_link(
        link: &str,
        site: &str,
        doctypes: &[String],
        workspaces: &[String],
    ) -> Option<Route> {
        let url = url::Url::parse(link.trim()).ok()?;
        let site = url::Url::parse(site).ok()?;
        if url.scheme() != "https"
            || url.host_str() != site.host_str()
            || url.port_or_known_default() != site.port_or_known_default()
        {
            return None;
        }
        let parts: Vec<String> = url
            .path_segments()?
            .filter(|p| !p.is_empty())
            .map(dec)
            .collect();
        let [root, rest @ ..] = parts.as_slice() else {
            return Some(Route::Home);
        };
        if root != "desk" && root != "app" {
            return None;
        }
        let known = |s: &String| doctypes.iter().find(|d| slug(d) == *s || *d == s).cloned();
        match rest {
            [] => Some(Route::Home),
            [r, name] if r == "query-report" => Some(Route::Report(name.clone())),
            [r, name] if r == "dashboard-view" => Some(Route::Dashboard(name.clone())),
            [first] => match workspaces.iter().find(|w| slug(w) == *first) {
                Some(w) => Some(Route::Workspace(w.clone())),
                None => known(first).map(|doctype| Route::List {
                    doctype,
                    filters: vec![],
                }),
            },
            [dt, view, ..] if view == "view" => known(dt).map(|doctype| Route::List {
                doctype,
                filters: vec![],
            }),
            // Names may contain slashes, "SINV/26-27/001", and links do not always escape them.
            [dt, name @ ..] => {
                let doctype = known(dt)?;
                let name = name.join("/");
                Some(if name.starts_with("new-") {
                    Route::New { doctype }
                } else {
                    Route::Form { doctype, name }
                })
            }
        }
    }
}

/// `in.lumevo.erp://setup?site=…&client_id=…`, which an administrator can hand out as a QR code.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SetupLink {
    pub site: String,
    pub client_id: Option<String>,
}

impl SetupLink {
    pub fn parse(link: &str) -> Option<Self> {
        let url = url::Url::parse(link.trim()).ok()?;
        if url.scheme() != "in.lumevo.erp" || url.host_str() != Some("setup") {
            return None;
        }
        let get = |k: &str| {
            url.query_pairs()
                .find(|(n, _)| n == k)
                .map(|(_, v)| v.into_owned())
        };
        Some(Self {
            site: normalize_site(&get("site")?).ok()?,
            client_id: get("client_id").filter(|c| !c.is_empty()),
        })
    }
}

/// Whether a normalized address is a server on this very device.
pub fn is_loopback(site: &str) -> bool {
    url::Url::parse(site)
        .ok()
        .and_then(|u| u.host_str().map(|h| matches!(h, "localhost" | "127.0.0.1")))
        .unwrap_or(false)
}

/// `erp.example.com/desk` -> `https://erp.example.com`. Plain HTTP is refused, except for this
/// device itself, which only developers use.
pub fn normalize_site(input: &str) -> Result<String, &'static str> {
    let s = input.trim();
    if s.is_empty() {
        return Err("Enter the address of your ERPNext site.");
    }
    let s = if s.contains("://") {
        s.to_string()
    } else {
        format!("https://{s}")
    };
    let url = url::Url::parse(&s).map_err(|_| "This is not a valid web address.")?;
    if !url.username().is_empty() || url.password().is_some() {
        return Err("Use a site address without credentials.");
    }
    let host = url
        .host_str()
        .filter(|h| !h.is_empty())
        .ok_or("This is not a valid web address.")?;
    let local = matches!(host, "localhost" | "127.0.0.1");
    match url.scheme() {
        "https" => {}
        "http" if local => {}
        "http" => {
            return Err(
                "The site must use https. A plain http address would expose your password.",
            );
        }
        _ => return Err("This is not a valid web address."),
    }
    Ok(url.origin().ascii_serialization())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hashes_round_trip() {
        for r in [
            Route::Home,
            Route::Form {
                doctype: "Sales Invoice".into(),
                name: "SINV/26-27/001 #é".into(),
            },
            Route::List {
                doctype: "ToDo".into(),
                filters: vec![Filter::new("status", "=", "Open/Closed")],
            },
            Route::Tool("jobs".into()),
        ] {
            assert_eq!(Route::from_hash(&r.to_hash()), r);
        }
        assert_eq!(Route::from_hash("#/nonsense/x"), Route::Home);
    }

    #[test]
    fn desk_links() {
        let dts = [
            "Work Order".to_string(),
            "Item".into(),
            "Sales Invoice".into(),
        ];
        let ws = ["Manufacturing".to_string()];
        let go = |l: &str| Route::from_desk_link(l, "https://erp.example.com", &dts, &ws);
        let form = |d: &str, n: &str| {
            Some(Route::Form {
                doctype: d.into(),
                name: n.into(),
            })
        };
        assert_eq!(
            go("https://erp.example.com/desk/work-order/MFG-WO-1"),
            form("Work Order", "MFG-WO-1")
        );
        assert_eq!(
            go("https://erp.example.com/app/sales-invoice/SINV/26/1"),
            form("Sales Invoice", "SINV/26/1")
        );
        assert_eq!(
            go("https://erp.example.com/desk/item/A%20B"),
            form("Item", "A B")
        );
        assert_eq!(
            go("https://erp.example.com/desk/manufacturing"),
            Some(Route::Workspace("Manufacturing".into()))
        );
        assert_eq!(
            go("https://erp.example.com/desk/item/view/list"),
            Some(Route::List {
                doctype: "Item".into(),
                filters: vec![]
            })
        );
        assert_eq!(
            go("https://erp.example.com/desk/query-report/Stock%20Balance"),
            Some(Route::Report("Stock Balance".into()))
        );
        assert_eq!(go("https://evil.example.com/desk/item/A"), None);
        assert_eq!(go("https://erp.example.com/files/x.pdf"), None);
    }

    #[test]
    fn sites() {
        assert_eq!(
            normalize_site(" erp.example.com/desk ").as_deref(),
            Ok("https://erp.example.com")
        );
        assert_eq!(
            normalize_site("https://a.b:8443/x?y").as_deref(),
            Ok("https://a.b:8443")
        );
        assert_eq!(
            normalize_site("http://localhost:8000").as_deref(),
            Ok("http://localhost:8000")
        );
        for bad in ["http://erp.example.com", "", "ftp://x", "https://"] {
            assert!(normalize_site(bad).is_err(), "{bad}");
        }
        let link = SetupLink::parse(
            "in.lumevo.erp://setup?site=https%3A%2F%2Ferp.example.com&client_id=abc",
        );
        assert_eq!(
            link,
            Some(SetupLink {
                site: "https://erp.example.com".into(),
                client_id: Some("abc".into())
            })
        );
        assert_eq!(SetupLink::parse("https://x/setup?site=y"), None);
    }
}
