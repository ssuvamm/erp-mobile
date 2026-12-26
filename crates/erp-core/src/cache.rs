//! Network-first reads and account-local storage. Only payloads, never the
//! transport envelope (which can contain a new session), go into SQLite.
use crate::{ApiError, ErrorKind, Result, client, queue, route};
use rusqlite::{Connection, OptionalExtension, params};
use serde_json::{Value, json};
use std::path::Path;

pub(crate) struct Store {
    pub(crate) db: Connection,
    pub(crate) account: String,
}

impl Store {
    pub(crate) fn open(input: &Value) -> Result<Self> {
        Self::for_user(input, client::field(input, "user")?)
    }

    fn for_user(input: &Value, user: &str) -> Result<Self> {
        let site = route::normalize_site(client::field(input, "site")?)
            .map_err(|e| ApiError::new(ErrorKind::Validation, e))?;
        let path = Path::new(client::field(input, "db")?);
        if !path.is_absolute() || user.trim().is_empty() {
            return Err(ApiError::storage(
                "Missing account or absolute database path.",
            ));
        }
        let db = Connection::open(path).map_err(ApiError::storage)?;
        db.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA secure_delete = ON;
             CREATE TABLE IF NOT EXISTS responses(
                account TEXT NOT NULL, kind TEXT NOT NULL, key TEXT NOT NULL,
                body TEXT NOT NULL, UNIQUE(account,kind,key)
             );
             CREATE TABLE IF NOT EXISTS drafts(
                id INTEGER PRIMARY KEY AUTOINCREMENT, account TEXT NOT NULL,
                doctype TEXT NOT NULL, name TEXT NOT NULL, doc TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending', error TEXT NOT NULL DEFAULT '',
                UNIQUE(account,doctype,name)
             );",
        )
        .map_err(ApiError::storage)?;
        Ok(Self {
            db,
            account: json!([site, user]).to_string(),
        })
    }

    fn clear(mut self) -> Result<Value> {
        let tx = self.db.transaction().map_err(ApiError::storage)?;
        tx.execute("DELETE FROM responses WHERE account=?1", [&self.account])
            .map_err(ApiError::storage)?;
        tx.execute("DELETE FROM drafts WHERE account=?1", [&self.account])
            .map_err(ApiError::storage)?;
        tx.commit().map_err(ApiError::storage)?;
        Ok(json!({"data":true}))
    }

    fn get(&self, kind: &str, key: &str) -> Option<Value> {
        let body: String = self
            .db
            .query_row(
                "SELECT body FROM responses WHERE account=?1 AND kind=?2 AND key=?3",
                params![self.account, kind, key],
                |r| r.get(0),
            )
            .optional()
            .ok()??;
        serde_json::from_str(&body).ok()
    }

    fn put(&mut self, kind: &str, key: &str, data: &Value) -> rusqlite::Result<()> {
        // REPLACE gives a refreshed entry a new rowid. Keep independent windows
        // so browsing pages cannot evict boot data, forms or their metadata.
        let tx = self.db.transaction()?;
        tx.execute(
            "INSERT OR REPLACE INTO responses(account,kind,key,body) VALUES(?1,?2,?3,?4)",
            params![self.account, kind, key, data.to_string()],
        )?;
        tx.execute(
            "DELETE FROM responses WHERE rowid IN (
                SELECT rowid FROM responses WHERE account=?1 AND kind=?2
                ORDER BY rowid DESC LIMIT -1 OFFSET 100)",
            params![self.account, kind],
        )?;
        tx.commit()
    }

    pub(crate) fn remember_doc(&mut self, data: &Value, doc: &Value) {
        let params = json!({"doctype":doc["doctype"], "name":doc["name"]});
        let key = read_key(GET_DOC, params);
        let _ = self.put("doc", &key, data);
    }
}

const GET_DOC: &str = "/api/method/frappe.desk.form.load.getdoc";

fn read_key(path: &str, mut params: Value) -> String {
    if params.is_null() {
        params = json!({});
    }
    params.sort_all_objects();
    json!([path, params]).to_string()
}

fn cache_key(input: &Value) -> Option<(&'static str, String)> {
    if input["op"] == "boot" {
        return Some(("boot", String::new()));
    }
    let path = input["path"].as_str()?;
    // Arbitrary RPC results (including auth endpoints) do not belong on disk.
    let kind = match path {
        GET_DOC | "/api/method/frappe.client.get" => "doc",
        "/api/method/frappe.desk.form.load.getdoctype" => "meta",
        "/api/method/frappe.desk.desktop.get_desktop_page" => "workspace",
        // Choosing a customer or an item for a draft has to work without a connection too.
        "/api/method/frappe.desk.search.search_link" => "search",
        "/api/method/frappe.desk.reportview.get"
        | "/api/method/frappe.desk.reportview.get_list"
        | "/api/method/frappe.client.get_list" => "page",
        "/api/method/frappe.desk.doctype.number_card.number_card.get_result"
        | "/api/method/frappe.desk.doctype.dashboard_chart.dashboard_chart.get"
        | "/api/method/frappe.desk.query_report.run" => "metric",
        "/api/method/frappe.desk.form.load.get_docinfo"
        | "/api/method/frappe.desk.notifications.get_open_count" => "docinfo",
        "/api/method/frappe.desk.doctype.notification_log.notification_log.get_notification_logs"
        | "/api/method/frappe.client.get_value" => "small",
        p if p.starts_with("/api/resource/") || p.starts_with("/api/v2/document/") => "resource",
        p if p.starts_with("/api/v2/doctype/") => "meta",
        _ => return None,
    };
    Some((kind, read_key(path, input["params"].clone())))
}

fn read_result(input: &Value, result: Result<Value>) -> Result<Value> {
    let Some((kind, key)) = cache_key(input) else {
        return result;
    };
    let Ok(mut store) = Store::open(input) else {
        return result;
    };
    match &result {
        Ok(response) => {
            let _ = store.put(kind, &key, &response["data"]);
        }
        Err(e) if e.is_network() => {
            if let Some(data) = store.get(kind, &key) {
                return Ok(json!({"data":data, "cached":true}));
            }
        }
        Err(e) if matches!(e.kind, ErrorKind::Permission | ErrorKind::NotFound) => {
            let _ = store.db.execute(
                "DELETE FROM responses WHERE account=?1 AND kind=?2 AND key=?3",
                params![store.account, kind, key],
            );
        }
        _ => {}
    }
    result
}

pub async fn dispatch(input: &Value) -> Result<Value> {
    dispatch_with(input, client::dispatch).await
}

async fn dispatch_with(
    input: &Value,
    mut send: impl AsyncFnMut(&Value) -> Result<Value>,
) -> Result<Value> {
    let op = client::field(input, "op")?;
    let get = op == "request" && input["method"] == "GET";
    if !get && matches!(op, "sync" | "save" | "upload" | "request") && input["writable"] != true {
        return Err(ApiError::new(
            ErrorKind::ReadOnly,
            "This site is read-only.",
        ));
    }
    // Screens show what is already on the phone first, then ask the server.
    if input["cache"] == "only" {
        let hit = cache_key(input).and_then(|(kind, key)| Store::open(input).ok()?.get(kind, &key));
        return hit
            .map(|data| json!({"data":data, "cached":true}))
            .ok_or_else(|| ApiError::new(ErrorKind::NotFound, "Not saved on this phone."));
    }
    match op {
        // The user's translations, kept apart from the start-up data because they are large.
        "messages" => Ok(json!({
            "data": Store::open(input)?.get("messages", "").unwrap_or_else(|| json!({}))
        })),
        "queue" => queue::list(Store::open(input)?),
        "queued" => queue::read(Store::open(input)?, &input["id"]),
        "discard" => queue::discard(Store::open(input)?, &input["id"]),
        "clear" => Store::open(input)?.clear(),
        "sync" => queue::sync(Store::open(input)?, input, send).await,
        "save" => queue::save(input, send).await,
        "password" | "otp" | "oauth_finish" | "boot" => {
            let mut result = send(input).await;
            let messages = result
                .as_mut()
                .ok()
                .and_then(|r| r.as_object_mut()?.remove("messages"));
            // Sign-in can be the only boot before the next offline launch.
            // A challenge has no user and must never enter the cache.
            if let Ok(response) = &result {
                if let Some(user) = response["data"]["user"].as_str()
                    && let Ok(mut store) = Store::for_user(input, user)
                {
                    let _ = store.put("boot", "", &response["data"]);
                    if let Some(words) = &messages {
                        let _ = store.put("messages", "", words);
                    }
                }
            } else if op == "boot" {
                return read_result(input, result);
            }
            result
        }
        _ if get => read_result(input, send(input).await),
        _ => send(input).await,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixture() -> (tempfile::TempDir, Value) {
        let dir = tempfile::tempdir().unwrap();
        let input = json!({
            "db":dir.path().join("fixture.db"), "site":"https://erp.example", "user":"alex",
            "session":{"sid":"first"}, "writable":true,
            "op":"save", "action":"Save", "doc":{"doctype":"Task","name":"T1","docstatus":0,"modified":"v1"}
        });
        (dir, input)
    }

    async fn offline(_: &Value) -> Result<Value> {
        Err(ApiError::new(ErrorKind::Offline, "offline"))
    }

    async fn unexpected(_: &Value) -> Result<Value> {
        panic!("unexpected network request")
    }

    async fn local(input: &Value, op: &str) -> Value {
        let mut args = input.clone();
        args["op"] = json!(op);
        dispatch_with(&args, unexpected).await.unwrap()["data"].take()
    }

    #[tokio::test]
    async fn cache_separates_accounts_and_pages_and_never_restores_a_session() {
        let (_dir, mut input) = fixture();
        input["op"] = json!("request");
        input["path"] = json!("/api/resource/Task");
        input["method"] = json!("GET");
        input["writable"] = json!(false);
        input["params"] = json!({"limit_start":0,"fields":["name"]});
        let result = dispatch_with(&input, async |_| {
            Ok(json!({"data":{"data":[1]},"session":"rotated"}))
        })
        .await
        .unwrap();
        assert_eq!(result["session"], "rotated");
        input["params"] = json!({"fields":["name"],"limit_start":0});
        let cached = dispatch_with(&input, offline).await.unwrap();
        assert_eq!(cached, json!({"data":{"data":[1]},"cached":true}));
        for (key, value) in [
            ("user", json!("sam")),
            ("site", json!("https://other.example")),
            ("params", json!({"limit_start":1})),
        ] {
            let mut other = input.clone();
            other[key] = value;
            assert_eq!(
                dispatch_with(&other, offline).await.unwrap_err().kind,
                ErrorKind::Offline
            );
        }
        let mut saved = input.clone();
        saved["cache"] = json!("only");
        assert_eq!(
            dispatch_with(&saved, unexpected).await.unwrap()["data"],
            json!({"data":[1]})
        );
        saved["params"] = json!({"limit_start":7});
        assert!(dispatch_with(&saved, unexpected).await.is_err());
        let denied = dispatch_with(&input, async |_| {
            Err(ApiError::new(ErrorKind::Permission, "denied"))
        })
        .await;
        assert_eq!(denied.unwrap_err().kind, ErrorKind::Permission);
        assert!(dispatch_with(&input, offline).await.is_err());
    }

    #[tokio::test]
    async fn translations_are_kept_per_account_and_left_out_of_the_reply() {
        let (_dir, mut input) = fixture();
        input["op"] = json!("password");
        let reply = dispatch_with(&input, async |_| {
            Ok(json!({"data":{"user":"alex"},"messages":{"Submit":"Buchen"}}))
        })
        .await
        .unwrap();
        assert_eq!(reply, json!({"data":{"user":"alex"}}));
        assert_eq!(local(&input, "messages").await, json!({"Submit":"Buchen"}));
        let mut other = input.clone();
        other["user"] = json!("sam");
        assert_eq!(local(&other, "messages").await, json!({}));
        local(&input, "clear").await;
        assert_eq!(local(&input, "messages").await, json!({}));
    }

    #[tokio::test]
    async fn login_boot_and_drafts_are_cleared_for_only_one_account() {
        let (_dir, mut input) = fixture();
        dispatch_with(&input, offline).await.unwrap();
        let mut other = input.clone();
        other["user"] = json!("sam");
        dispatch_with(&other, offline).await.unwrap();
        input["op"] = json!("password");
        input["writable"] = json!(false);
        dispatch_with(&input, async |_| {
            Ok(json!({"data":{"user":"alex"},"session":"secret"}))
        })
        .await
        .unwrap();
        input["op"] = json!("boot");
        assert_eq!(
            dispatch_with(&input, offline).await.unwrap(),
            json!({"data":{"user":"alex"},"cached":true})
        );
        local(&input, "clear").await;
        assert!(dispatch_with(&input, offline).await.is_err());
        assert_eq!(local(&input, "queue").await["items"], json!([]));
        assert_eq!(local(&other, "queue").await["items"][0]["name"], "T1");
    }

    #[tokio::test]
    async fn writes_require_explicit_consent_and_only_offline_drafts_queue() {
        for op in ["save", "sync", "upload", "request"] {
            let input = json!({"op":op,"method":"POST","writable":"true"});
            assert_eq!(
                dispatch_with(&input, unexpected).await.unwrap_err().kind,
                ErrorKind::ReadOnly
            );
        }
        let (_dir, mut input) = fixture();
        let result = dispatch_with(&input, async |_| {
            Err(ApiError::new(ErrorKind::Timeout, "timeout"))
        })
        .await;
        assert_eq!(result.unwrap_err().kind, ErrorKind::Timeout);
        for action in ["Submit", "Cancel", "Update"] {
            input["action"] = json!(action);
            assert!(dispatch_with(&input, offline).await.is_err());
        }
        input["action"] = json!("Save");
        input["doc"]["docstatus"] = json!(1);
        assert!(dispatch_with(&input, offline).await.is_err());
        assert_eq!(local(&input, "queue").await["items"], json!([]));
    }

    #[tokio::test]
    async fn save_returns_the_document_and_refreshes_the_offline_form() {
        let (_dir, mut input) = fixture();
        input["action"] = json!("Submit");
        let result = dispatch_with(&input, async |req: &Value| {
            assert_eq!(req["path"], "/api/method/frappe.desk.form.save.savedocs");
            assert_eq!(req["params"]["action"], "Submit");
            Ok(
                json!({"data":{"docs":[{"doctype":"Task","name":"T1","docstatus":1}],
                "docinfo":{"permissions":{"read":1}}},"session":{"sid":"next"}}),
            )
        })
        .await
        .unwrap();
        assert_eq!(result["data"]["docstatus"], 1);
        assert_eq!(result["session"]["sid"], "next");
        input["op"] = json!("request");
        input["path"] = json!(GET_DOC);
        input["method"] = json!("GET");
        input["params"] = json!({"name":"T1","doctype":"Task"});
        let cached = dispatch_with(&input, offline).await.unwrap();
        assert_eq!(cached["data"]["docs"][0], result["data"]);
        assert_eq!(cached["data"]["docinfo"]["permissions"]["read"], 1);
    }

    #[tokio::test]
    async fn interrupted_replay_is_not_automatically_repeated() {
        let (_dir, mut input) = fixture();
        input["doc"] = json!({"doctype":"Task","name":"new-task-1","__islocal":1,"docstatus":0});
        dispatch_with(&input, offline).await.unwrap();
        input["op"] = json!("sync");
        dispatch_with(&input, offline).await.unwrap();
        assert_eq!(
            local(&input, "queue").await["items"][0]["status"],
            "pending"
        );
        let mut replay = std::pin::pin!(dispatch_with(&input, async |_: &Value| {
            std::future::pending::<Result<Value>>().await
        }));
        assert!(futures_util::poll!(replay.as_mut()).is_pending());
        assert_eq!(local(&input, "sync").await["synced"], 0);
        assert_eq!(
            local(&input, "queue").await["items"][0]["status"],
            "uncertain"
        );
    }

    #[tokio::test]
    async fn replay_propagates_sessions_and_never_retries_conflicts_or_ambiguous_writes() {
        let (_dir, mut input) = fixture();
        for name in ["T1", "T2", "T3", "T4"] {
            input["doc"]["name"] = json!(name);
            assert_eq!(
                dispatch_with(&input, offline).await.unwrap()["data"]["queued"],
                true
            );
        }
        input["op"] = json!("sync");
        let response = dispatch_with(&input, async |req: &Value| {
            assert_eq!(req["method"], "POST");
            assert_eq!(req["params"]["action"], "Save");
            let doc: Value = serde_json::from_str(req["params"]["doc"].as_str().unwrap()).unwrap();
            assert_eq!(doc["modified"], "v1");
            let name = doc["name"].as_str().unwrap();
            assert_eq!(
                req["session"]["sid"],
                match name {
                    "T1" => "first",
                    "T2" | "T3" => "T1",
                    _ => "T3",
                }
            );
            match name {
                "T2" => Err(ApiError::new(ErrorKind::Conflict, "changed")),
                "T4" => Err(ApiError::new(ErrorKind::Timeout, "timeout")),
                _ => Ok(json!({"data":{"docs":[doc]},"session":{"sid":name}})),
            }
        })
        .await
        .unwrap();
        assert_eq!(response["session"]["sid"], "T3");
        assert_eq!(response["data"]["synced"], 2);
        assert_eq!(response["data"]["issues"].as_array().unwrap().len(), 2);
        assert_eq!(local(&input, "sync").await["synced"], 0);
        let queue = local(&input, "queue").await;
        assert_eq!(queue["items"][0]["status"], "conflict");
        assert_eq!(queue["items"][1]["status"], "uncertain");
        input["id"] = queue["items"][0]["id"].clone();
        assert_eq!(
            local(&input, "queued").await["name"],
            queue["items"][0]["name"]
        );
        assert_eq!(local(&input, "discard").await, true);
        assert_eq!(
            local(&input, "queue").await["items"]
                .as_array()
                .unwrap()
                .len(),
            1
        );
    }
}
