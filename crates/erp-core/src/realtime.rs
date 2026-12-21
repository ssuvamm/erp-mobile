//! Watch the authenticated Frappe namespace until a notification arrives or the foreground lease ends.
use crate::{ApiError, ErrorKind, Result, auth::Session};
use futures_util::{SinkExt, StreamExt};
use serde_json::{Value, json};
use std::time::Duration;
use tokio_tungstenite::{
    connect_async,
    tungstenite::{Message, client::IntoClientRequest},
};

pub async fn listen(i: &Value) -> Result<Value> {
    let failed = || ApiError::new(ErrorKind::Offline, "Live updates are unavailable.");
    let site = i["site"].as_str().ok_or_else(failed)?;
    let session = Session::load(site, &i["session"])?;
    let host = url::Url::parse(site)
        .ok()
        .and_then(|u| u.host_str().map(String::from))
        .ok_or_else(failed)?;
    let address = format!(
        "wss://{}/socket.io/?EIO=4&transport=websocket",
        site.strip_prefix("https://").ok_or_else(failed)?
    );
    let mut req = address.into_client_request().map_err(|_| failed())?;
    req.headers_mut()
        .insert("Origin", site.parse().map_err(|_| failed())?);
    let (key, value) = match session {
        Session::Cookie { sid, .. } => ("Cookie", format!("sid={sid}")),
        Session::OAuth { access_token, .. } => ("Authorization", format!("Bearer {access_token}")),
    };
    let mut header = tokio_tungstenite::tungstenite::http::HeaderValue::from_str(&value)
        .map_err(|_| failed())?;
    header.set_sensitive(true);
    req.headers_mut().insert(key, header);
    #[allow(deprecated)]
    let _ = rustls::crypto::ring::default_provider().install_default();
    let changed = tokio::time::timeout(Duration::from_secs(65), async {
        let (mut socket, _) = connect_async(req).await.map_err(|_| failed())?;
        while let Some(packet) = socket.next().await {
            let Message::Text(text) = packet.map_err(|_| failed())? else {
                continue;
            };
            let reply = if text.starts_with('0') {
                format!("40/{host},")
            } else if text == "2" {
                "3".to_string()
            } else if text.starts_with("44") {
                return Err(failed());
            } else if text.starts_with("42/")
                && (text.contains("\"notification\"")
                    || text.contains("\"notification_log_update\""))
            {
                return Ok(true);
            } else {
                continue;
            };
            socket
                .send(Message::Text(reply.into()))
                .await
                .map_err(|_| failed())?;
        }
        Err(failed())
    })
    .await
    .unwrap_or(Ok(false))?;
    Ok(json!({"data":changed}))
}
