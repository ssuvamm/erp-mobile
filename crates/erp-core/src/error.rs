//! One error type for the whole app, always with text a person can read.

use crate::html::strip_html;
use serde::{Deserialize, Serialize};
use serde_json::Value;

pub type Result<T, E = ApiError> = std::result::Result<T, E>;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ErrorKind {
    /// The phone could not reach the server.
    Offline,
    /// The request was sent but no answer arrived. A write may or may not have happened.
    Timeout,
    AuthExpired,
    Permission,
    NotFound,
    Validation,
    /// The document changed on the server after it was opened.
    Conflict,
    RateLimited,
    Server,
    /// A build with writes switched off refused to send a change.
    ReadOnly,
    Parse,
    Storage,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[error("{message}")]
pub struct ApiError {
    pub kind: ErrorKind,
    pub title: Option<String>,
    pub message: String,
}

impl ApiError {
    pub fn new(kind: ErrorKind, message: impl Into<String>) -> Self {
        Self {
            kind,
            title: None,
            message: message.into(),
        }
    }
    pub fn storage(e: impl std::fmt::Display) -> Self {
        Self::new(
            ErrorKind::Storage,
            format!("Could not use the storage on this phone: {e}"),
        )
    }
    pub fn parse(what: &str, e: impl std::fmt::Display) -> Self {
        Self::new(
            ErrorKind::Parse,
            format!("The server sent {what} this app could not read ({e})."),
        )
    }
    pub fn is_network(&self) -> bool {
        matches!(self.kind, ErrorKind::Offline | ErrorKind::Timeout)
    }
}

/// Text of the messages Frappe attaches to a response, for v1 (`_server_messages`) and v2
/// (`messages`) alike.
pub fn server_messages(body: &Value) -> Vec<(Option<String>, String)> {
    let mut out = Vec::new();
    let mut push = |v: &Value| {
        // v1 wraps each message in another layer of JSON text.
        let parsed = v
            .as_str()
            .and_then(|s| serde_json::from_str::<Value>(s).ok());
        let m = parsed.as_ref().unwrap_or(v);
        let (title, msg) = match m {
            Value::Object(o) => (
                o.get("title")
                    .and_then(Value::as_str)
                    .map(strip_html)
                    .filter(|t| !t.is_empty()),
                o.get("message").map(crate::value::text).unwrap_or_default(),
            ),
            other => (None, crate::value::text(other)),
        };
        let msg = strip_html(&msg);
        if !msg.is_empty() {
            out.push((title, msg));
        }
    };
    if let Some(list) = body
        .get("_server_messages")
        .and_then(Value::as_str)
        .and_then(|s| serde_json::from_str::<Vec<Value>>(s).ok())
    {
        list.iter().for_each(&mut push);
    }
    if let Some(list) = body.get("messages").and_then(Value::as_array) {
        list.iter().for_each(&mut push);
    }
    out
}

/// Turn an unsuccessful response into something worth showing. Stack traces never get through.
pub fn from_response(status: u16, body: &str) -> ApiError {
    let json: Value = serde_json::from_str(body).unwrap_or(Value::Null);
    let v2 = json.get("errors").and_then(|e| e.get(0));
    let exc_type = json
        .get("exc_type")
        .or_else(|| v2.and_then(|e| e.get("type")))
        .and_then(Value::as_str)
        .unwrap_or("");

    let kind = match exc_type {
        "TimestampMismatchError" => ErrorKind::Conflict,
        "PermissionError" => ErrorKind::Permission,
        "DoesNotExistError" | "PageDoesNotExistError" => ErrorKind::NotFound,
        "AuthenticationError" | "SessionExpired" | "CSRFTokenError" => ErrorKind::AuthExpired,
        "" => match status {
            401 => ErrorKind::AuthExpired,
            403 => ErrorKind::Permission,
            404 => ErrorKind::NotFound,
            409 => ErrorKind::Conflict,
            417 => ErrorKind::Validation,
            429 => ErrorKind::RateLimited,
            _ => ErrorKind::Server,
        },
        _ if status == 401 => ErrorKind::AuthExpired,
        _ if (400..500).contains(&status) => ErrorKind::Validation,
        _ => ErrorKind::Server,
    };

    let mut title = None;
    let mut lines: Vec<String> = Vec::new();
    let mut add = |t: Option<String>, m: String| {
        if title.is_none() {
            title = t;
        }
        if !lines.contains(&m) {
            lines.push(m);
        }
    };
    for (t, m) in server_messages(&json) {
        add(t, m);
    }
    if let Some(e) = v2 {
        let msg = strip_html(e.get("message").and_then(Value::as_str).unwrap_or(""));
        if !msg.is_empty() {
            let t = e
                .get("title")
                .and_then(Value::as_str)
                .map(strip_html)
                .filter(|t| !t.is_empty());
            add(t, msg);
        }
    }
    if lines.is_empty() {
        // "frappe.exceptions.ValidationError: Qty is required" -> "Qty is required"
        let exception = json
            .get("exception")
            .or_else(|| v2.and_then(|e| e.get("exception")))
            .and_then(Value::as_str)
            .and_then(|s| s.trim().lines().last())
            .and_then(|l| l.split_once(": "))
            .map(|(_, m)| strip_html(m))
            .filter(|m| !m.is_empty() && kind != ErrorKind::Server);
        if let Some(m) = exception {
            lines.push(m);
        }
    }
    if lines.is_empty() {
        lines.push(fallback(kind, status).to_string());
    }
    ApiError {
        kind,
        title,
        message: lines.join("\n"),
    }
}

fn fallback(kind: ErrorKind, status: u16) -> &'static str {
    match (kind, status) {
        (ErrorKind::AuthExpired, _) => "Your sign-in has expired. Please sign in again.",
        (ErrorKind::Permission, _) => "You do not have permission to do this.",
        (ErrorKind::NotFound, _) => {
            "This record was not found. It may have been deleted or renamed."
        }
        (ErrorKind::Conflict, _) => {
            "This document was changed by someone else after you opened it."
        }
        (ErrorKind::RateLimited, _) => "Too many requests. Wait a moment and try again.",
        (_, 502..=504 | 520..=530) => {
            "The ERP server is not answering right now. It may be restarting. Try again in a minute."
        }
        (ErrorKind::Validation, _) => {
            "The server did not accept this. Check the values and try again."
        }
        _ => {
            "Something went wrong on the server. Try again, and tell your administrator if it keeps happening."
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn v1_server_messages_are_unwrapped() {
        let inner =
            json!({"title": "Missing", "message": "Row <b>1</b>: Qty is required"}).to_string();
        let body = json!({
            "exc_type": "ValidationError",
            "exception": "frappe.exceptions.ValidationError: x",
            "exc": "[\"Traceback (most recent call last)...\"]",
            "_server_messages": json!([inner]).to_string(),
        });
        let e = from_response(417, &body.to_string());
        assert_eq!(e.kind, ErrorKind::Validation);
        assert_eq!(e.title.as_deref(), Some("Missing"));
        assert_eq!(e.message, "Row 1: Qty is required");
    }

    #[test]
    fn v2_errors_and_conflict() {
        let body = json!({"errors": [{"type": "TimestampMismatchError", "message": "Document has been modified"}]});
        let e = from_response(417, &body.to_string());
        assert_eq!(
            (e.kind, e.message.as_str()),
            (ErrorKind::Conflict, "Document has been modified")
        );
    }

    #[test]
    fn traces_and_html_pages_never_reach_the_user() {
        let e = from_response(
            500,
            r#"{"exc":"[\"Traceback...\"]","exception":"KeyError: 'secret_path'","exc_type":"KeyError"}"#,
        );
        assert!(!e.message.contains("Traceback") && !e.message.contains("secret_path"));
        let e = from_response(503, "<html><h1>Error 503</h1></html>");
        assert_eq!(e.kind, ErrorKind::Server);
        assert!(e.message.contains("not answering"));
    }
}
