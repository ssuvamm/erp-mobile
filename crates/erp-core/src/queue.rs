//! Only a failed connection is safe to retry. Once a write may have reached
//! Frappe, leave it for inspection, including after a crash during sync.
use crate::{ApiError, ErrorKind, Result, cache::Store, client::field, value::truthy};
use rusqlite::{OptionalExtension, params};
use serde_json::{Value, json};

const UNCERTAIN: &str =
    "Check the server before saving again. This change may already have been saved.";

fn draft(doc: &Value) -> bool {
    let local = doc["__islocal"] == 1 || doc["__islocal"] == true || doc["__islocal"] == "1";
    (doc.get("docstatus").is_none() || doc["docstatus"] == 0 || doc["docstatus"] == "0")
        && field(doc, "doctype").is_ok()
        && field(doc, "name").is_ok()
        && !truthy(&doc["amended_from"])
        && !truthy(&doc["workflow_state"])
        && (local || field(doc, "modified").is_ok())
}

fn request(input: &Value, doc: &Value, action: &str) -> Value {
    // Keep the original modified timestamp. Frappe checks it under the
    // document lock and rejects stale edits with TimestampMismatchError.
    json!({
        "site":input["site"], "session":input["session"], "writable":true,
        "op":"request", "method":"POST", "path":"/api/method/frappe.desk.form.save.savedocs",
        "params":{"doc":doc.to_string(), "action":action}
    })
}

fn saved<'a>(data: &'a Value, doc: &Value) -> Result<&'a Value> {
    data["docs"]
        .as_array()
        .and_then(|docs| {
            docs.iter()
                .find(|d| d["doctype"] == doc["doctype"] && field(d, "name").is_ok())
        })
        .ok_or_else(|| ApiError::new(ErrorKind::Parse, UNCERTAIN))
}

pub(crate) async fn save(
    input: &Value,
    mut send: impl AsyncFnMut(&Value) -> Result<Value>,
) -> Result<Value> {
    let doc = &input["doc"];
    field(doc, "doctype")?;
    let action = field(input, "action")?;
    if !matches!(action, "Save" | "Submit" | "Cancel" | "Update") {
        return Err(ApiError::new(
            ErrorKind::Validation,
            "Unknown document action.",
        ));
    }
    match send(&request(input, doc, action)).await {
        Ok(mut result) => {
            let data = result["data"].take();
            let updated = saved(&data, doc)?;
            if let Ok(mut store) = Store::open(input) {
                store.remember_doc(&data, updated);
            }
            result["data"] = updated.clone();
            Ok(result)
        }
        Err(e) if e.kind == ErrorKind::Offline && action == "Save" && draft(doc) => {
            let store = Store::open(input)?;
            let inserted = store
                .db
                .execute(
                    "INSERT INTO drafts(account,doctype,name,doc) VALUES(?1,?2,?3,?4)
                 ON CONFLICT(account,doctype,name) DO NOTHING",
                    params![
                        store.account,
                        field(doc, "doctype")?,
                        field(doc, "name")?,
                        doc.to_string()
                    ],
                )
                .map_err(ApiError::storage)?;
            if inserted == 0 {
                return Err(ApiError::new(
                    ErrorKind::Conflict,
                    "A change for this document is already in the queue. Review it before saving again.",
                ));
            }
            Ok(json!({"data":{"queued":true}}))
        }
        Err(e) => Err(e),
    }
}

pub(crate) fn list(store: Store) -> Result<Value> {
    let mut stmt = store
        .db
        .prepare("SELECT id,doctype,name,status,error FROM drafts WHERE account=?1 ORDER BY id")
        .map_err(ApiError::storage)?;
    let items = stmt
        .query_map([&store.account], |r| {
            Ok(json!({
                "id":r.get::<_, i64>(0)?, "doctype":r.get::<_, String>(1)?,
                "name":r.get::<_, String>(2)?, "status":r.get::<_, String>(3)?,
                "error":r.get::<_, String>(4)?
            }))
        })
        .map_err(ApiError::storage)?
        .collect::<rusqlite::Result<Vec<_>>>()
        .map_err(ApiError::storage)?;
    Ok(json!({"data":{"items":items}}))
}

fn number(id: &Value) -> Result<i64> {
    id.as_i64()
        .or_else(|| id.as_str()?.parse().ok())
        .ok_or_else(|| ApiError::new(ErrorKind::Validation, "Missing draft ID."))
}

/// One waiting document in full, to look at it or to go on editing.
pub(crate) fn read(store: Store, id: &Value) -> Result<Value> {
    let body: Option<String> = store
        .db
        .query_row(
            "SELECT doc FROM drafts WHERE account=?1 AND id=?2",
            params![store.account, number(id)?],
            |r| r.get(0),
        )
        .optional()
        .map_err(ApiError::storage)?;
    let body =
        body.ok_or_else(|| ApiError::new(ErrorKind::NotFound, "This draft is already gone."))?;
    let doc: Value = serde_json::from_str(&body).map_err(ApiError::storage)?;
    Ok(json!({"data":doc}))
}

pub(crate) fn discard(store: Store, id: &Value) -> Result<Value> {
    let id = number(id)?;
    let removed = store
        .db
        .execute(
            "DELETE FROM drafts WHERE account=?1 AND id=?2",
            params![store.account, id],
        )
        .map_err(ApiError::storage)?;
    Ok(json!({"data":removed == 1}))
}

fn pending(store: &Store) -> rusqlite::Result<Vec<i64>> {
    let mut stmt = store
        .db
        .prepare("SELECT id FROM drafts WHERE account=?1 AND status='pending' ORDER BY id")?;
    stmt.query_map([&store.account], |r| r.get(0))?.collect()
}

fn claim(store: &Store, id: i64) -> Result<Option<Value>> {
    // Commit the claim before sending. Other syncs will skip it, and no
    // transaction or SQLite lock is held across an await.
    let body: Option<String> = store
        .db
        .query_row(
            "UPDATE drafts SET status='uncertain', error=?3
         WHERE account=?1 AND id=?2 AND status='pending' RETURNING doc",
            params![store.account, id, UNCERTAIN],
            |r| r.get(0),
        )
        .optional()
        .map_err(ApiError::storage)?;
    body.map(|body| serde_json::from_str(&body).map_err(ApiError::storage))
        .transpose()
}

pub(crate) async fn sync(
    mut store: Store,
    input: &Value,
    mut send: impl AsyncFnMut(&Value) -> Result<Value>,
) -> Result<Value> {
    let mut synced = 0;
    let mut issues = Vec::new();
    let mut output = json!({});
    let mut context = input.clone();
    for id in pending(&store).map_err(ApiError::storage)? {
        let Some(doc) = claim(&store, id)? else {
            continue;
        };
        let result = if draft(&doc) {
            send(&request(&context, &doc, "Save")).await
        } else {
            Err(ApiError::new(
                ErrorKind::Validation,
                "This draft requires review.",
            ))
        };
        let error = match result {
            Ok(response) => {
                if let Some(session) = response.get("session") {
                    context["session"] = session.clone();
                    output["session"] = session.clone();
                }
                let data = &response["data"];
                match saved(data, &doc) {
                    Ok(updated) => {
                        store
                            .db
                            .execute(
                                "DELETE FROM drafts WHERE account=?1 AND id=?2",
                                params![store.account, id],
                            )
                            .map_err(ApiError::storage)?;
                        store.remember_doc(data, updated);
                        synced += 1;
                        continue;
                    }
                    Err(e) => e,
                }
            }
            Err(e) => e,
        };
        let (status, stop) = match error.kind {
            ErrorKind::Offline | ErrorKind::AuthExpired | ErrorKind::RateLimited => {
                ("pending", true)
            }
            ErrorKind::Conflict | ErrorKind::NotFound => ("conflict", false),
            ErrorKind::Validation | ErrorKind::Permission => ("failed", false),
            _ => ("uncertain", true),
        };
        let message = if status == "uncertain" {
            UNCERTAIN
        } else {
            &error.message
        };
        store
            .db
            .execute(
                "UPDATE drafts SET status=?3,error=?4 WHERE account=?1 AND id=?2",
                params![store.account, id, status, message],
            )
            .map_err(ApiError::storage)?;
        issues.push(format!(
            "{} {}: {message}",
            field(&doc, "doctype")?,
            field(&doc, "name")?
        ));
        if stop {
            break;
        }
    }
    output["data"] = json!({"synced":synced, "issues":issues});
    Ok(output)
}
