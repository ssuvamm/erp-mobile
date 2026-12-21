//! Frappe password / two-factor and public-client OAuth sign-in.
//! Session and pending values contain secrets. Never derive Debug or include them in errors.

use crate::client::{field, http, sign_in_response};
use crate::{ApiError, ErrorKind, Result};
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use reqwest::{
    RequestBuilder,
    header::{COOKIE, HeaderValue},
};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::time::{SystemTime, UNIX_EPOCH};
use url::Url;

const CALLBACK: &str = "in.lumevo.erp://oauth/callback";
const OAUTH: &str = "/api/method/frappe.integrations.oauth2";

#[derive(Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub(crate) enum Session {
    Cookie {
        site: String,
        sid: String,
        csrf: String,
    },
    OAuth {
        site: String,
        client_id: String,
        access_token: String,
        refresh_token: String,
        expires_at: u64,
    },
}

fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}

pub(crate) fn expired() -> ApiError {
    ApiError::new(ErrorKind::AuthExpired, "Please sign in again to continue.")
}

fn sensitive(value: &str) -> Result<HeaderValue> {
    let mut header = HeaderValue::from_str(value).map_err(|_| expired())?;
    header.set_sensitive(true);
    Ok(header)
}

impl Session {
    pub(crate) fn load(site: &str, stored: &Value) -> Result<Self> {
        let session: Self = Self::deserialize(stored).map_err(|_| expired())?;
        let owner = match &session {
            Self::Cookie { site, .. } | Self::OAuth { site, .. } => site,
        };
        if owner != site {
            return Err(expired());
        }
        Ok(session)
    }

    pub(crate) async fn refresh(&mut self) -> Result<()> {
        if let Self::OAuth {
            site,
            client_id,
            refresh_token,
            expires_at,
            ..
        } = self
            && *expires_at <= now() + 60
        {
            if refresh_token.is_empty() {
                return Err(expired());
            }
            *self = token(
                site,
                client_id,
                &[
                    ("grant_type", "refresh_token"),
                    ("refresh_token", refresh_token),
                ],
                refresh_token,
            )
            .await?;
        }
        Ok(())
    }

    pub(crate) fn authorize(&self, request: RequestBuilder, write: bool) -> Result<RequestBuilder> {
        match self {
            Self::OAuth { access_token, .. } => Ok(request.bearer_auth(access_token)),
            Self::Cookie { sid, csrf, .. } => {
                let request = request.header(COOKIE, sensitive(&format!("sid={sid}"))?);
                if write {
                    if csrf.is_empty() {
                        return Err(expired());
                    }
                    Ok(request.header("X-Frappe-CSRF-Token", sensitive(csrf)?))
                } else {
                    Ok(request)
                }
            }
        }
    }
}

// Frappe stores the password against tmp_id for the second step. The app need
// neither retain nor resubmit the password after receiving this challenge.
pub(crate) enum Login {
    Challenge(Value),
    SignedIn(Session),
}

pub(crate) async fn login(site: &str, input: &Value, otp: bool) -> Result<Login> {
    let keys = if otp {
        ["tmp_id", "otp"]
    } else {
        ["usr", "pwd"]
    };
    let form = [
        (keys[0], field(input, keys[0])?),
        (keys[1], field(input, keys[1])?),
    ];
    let request = http()?.post(format!("{site}/api/method/login")).form(&form);
    let (body, sid) = sign_in_response(request).await?;
    if let Some(id) = body["tmp_id"].as_str().filter(|id| !id.is_empty()) {
        let message = body["verification"]["prompt"]
            .as_str()
            .filter(|s| !s.is_empty())
            .map(crate::html::strip_html)
            .unwrap_or_else(|| "Enter the code from your authenticator app.".into());
        return Ok(Login::Challenge(
            json!({"otp":true, "tmp_id":id, "message":message}),
        ));
    }
    match body["message"].as_str() {
        Some("Password Reset") => {
            return Err(ApiError::new(
                ErrorKind::AuthExpired,
                "Your password has expired. Check your email to reset it.",
            ));
        }
        Some("No App") => {
            return Err(ApiError::new(
                ErrorKind::Permission,
                "This user does not have desk access.",
            ));
        }
        _ => {}
    }
    Ok(Login::SignedIn(Session::Cookie {
        site: site.into(),
        sid: sid.ok_or_else(expired)?,
        csrf: String::new(),
    }))
}

#[derive(Serialize, Deserialize)]
struct Pending {
    site: String,
    client_id: String,
    state: String,
    verifier: String,
    created_at: u64,
}

pub(crate) fn start(site: &str, client_id: &str) -> Result<Value> {
    let pending = Pending {
        site: site.into(),
        client_id: client_id.into(),
        state: URL_SAFE_NO_PAD.encode(rand::random::<[u8; 32]>()),
        verifier: URL_SAFE_NO_PAD.encode(rand::random::<[u8; 32]>()),
        created_at: now(),
    };
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(pending.verifier.as_bytes()));
    let url = Url::parse_with_params(
        &format!("{site}{OAUTH}.authorize"),
        [
            ("response_type", "code"),
            ("client_id", client_id),
            ("scope", "all"),
            ("redirect_uri", CALLBACK),
            ("state", &pending.state),
            ("code_challenge_method", "S256"),
            ("code_challenge", &challenge),
        ],
    )
    .map_err(|_| ApiError::new(ErrorKind::Validation, "Invalid sign-in address."))?;
    Ok(json!({"url":url.as_str(), "pending":pending}))
}

pub(crate) async fn finish(site: &str, input: &Value) -> Result<Session> {
    let pending = Pending::deserialize(&input["pending"]).map_err(|_| expired())?;
    if pending.site != site
        || pending.state.is_empty()
        || now().saturating_sub(pending.created_at) > 900
    {
        return Err(expired());
    }
    let callback = field(input, "callback")?;
    let (base, query) = callback.split_once('?').ok_or_else(expired)?;
    if base != CALLBACK || query.contains('#') {
        return Err(expired());
    }
    let mut state = None;
    let mut code = None;
    for (key, value) in url::form_urlencoded::parse(query.as_bytes()) {
        match key.as_ref() {
            "state" if state.is_none() => state = Some(value),
            "code" if code.is_none() && !value.is_empty() => code = Some(value),
            "error" | "state" | "code" => return Err(expired()),
            _ => {}
        }
    }
    if state.as_deref() != Some(pending.state.as_str()) {
        return Err(expired());
    }
    token(
        site,
        &pending.client_id,
        &[
            ("grant_type", "authorization_code"),
            ("code", &code.ok_or_else(expired)?),
            ("redirect_uri", CALLBACK),
            ("code_verifier", &pending.verifier),
        ],
        "",
    )
    .await
}

async fn token(
    site: &str,
    client_id: &str,
    grant: &[(&str, &str)],
    previous: &str,
) -> Result<Session> {
    let mut form = grant.to_vec();
    form.push(("client_id", client_id));
    let request = http()?.post(format!("{site}{OAUTH}.get_token")).form(&form);
    let (body, _) = sign_in_response(request).await?;
    let access = body["access_token"]
        .as_str()
        .filter(|s| !s.is_empty())
        .ok_or_else(expired)?;
    let lifetime = body["expires_in"]
        .as_u64()
        .or_else(|| body["expires_in"].as_str()?.parse().ok())
        .filter(|n| *n > 0)
        .ok_or_else(expired)?;
    Ok(Session::OAuth {
        site: site.into(),
        client_id: client_id.into(),
        access_token: access.into(),
        refresh_token: body["refresh_token"]
            .as_str()
            .filter(|s| !s.is_empty())
            .unwrap_or(previous)
            .into(),
        expires_at: now().saturating_add(lifetime),
    })
}
