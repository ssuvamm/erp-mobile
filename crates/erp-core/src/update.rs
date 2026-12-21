//! Self-update: what is on offer, and whether it may be trusted.

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Manifest {
    pub version_code: u32,
    pub version_name: String,
    /// Older builds than this must update before they can be used.
    pub min_version_code: u32,
    pub notes: String,
    pub apk_url: String,
    /// Lowercase hex.
    pub sha256: String,
    pub size: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum Offer {
    UpToDate,
    Available(Manifest),
    Required(Manifest),
}

pub fn decide(manifest: Manifest, installed: u32) -> Offer {
    if installed < manifest.min_version_code.min(manifest.version_code) {
        Offer::Required(manifest)
    } else if installed < manifest.version_code {
        Offer::Available(manifest)
    } else {
        Offer::UpToDate
    }
}

/// Android version code for `1.4.2`: 10402.
pub fn version_code(name: &str) -> Option<u32> {
    let core = name.split(['-', '+']).next()?;
    let parts: Vec<u32> = core
        .split('.')
        .map(str::parse)
        .collect::<Result<_, _>>()
        .ok()?;
    let [major, minor, patch] = parts[..] else {
        return None;
    };
    (minor < 100 && patch < 100 && major < 200_000).then(|| major * 10_000 + minor * 100 + patch)
}

pub fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    hex(&Sha256::digest(bytes))
}

#[cfg(feature = "native")]
mod signed {
    use super::Manifest;
    use crate::error::{ApiError, ErrorKind, Result};
    use base64::{Engine, engine::general_purpose::STANDARD};
    use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};

    fn untrusted(why: &str) -> ApiError {
        ApiError::new(
            ErrorKind::Validation,
            format!("The update was refused because it could not be verified: {why}."),
        )
    }

    fn decode<const N: usize>(what: &str, s: &str) -> Result<[u8; N]> {
        let bytes = STANDARD.decode(s.trim()).map_err(|_| untrusted(what))?;
        bytes.try_into().map_err(|_| untrusted(what))
    }

    /// Check the signature over the exact bytes received, and only then read them.
    pub fn verify(body: &[u8], signature: &str, public_key: &str) -> Result<Manifest> {
        let key = VerifyingKey::from_bytes(&decode("bad public key", public_key)?)
            .map_err(|_| untrusted("bad public key"))?;
        let sig = Signature::from_bytes(&decode("bad signature", signature)?);
        key.verify(body, &sig)
            .map_err(|_| untrusted("the signature does not match"))?;
        let m: Manifest = serde_json::from_slice(body)
            .map_err(|e| ApiError::parse("an update description", e))?;
        if !m.apk_url.starts_with("https://") {
            return Err(untrusted("the download address is not secure"));
        }
        Ok(m)
    }

    pub fn sign(body: &[u8], secret: &str) -> Result<String> {
        let key = SigningKey::from_bytes(&decode("bad signing key", secret)?);
        Ok(STANDARD.encode(key.sign(body).to_bytes()))
    }

    /// `(secret, public)`, base64.
    pub fn generate_keys() -> (String, String) {
        let secret: [u8; 32] = rand::random();
        let public = SigningKey::from_bytes(&secret).verifying_key();
        (STANDARD.encode(secret), STANDARD.encode(public.to_bytes()))
    }
}
#[cfg(feature = "native")]
pub use signed::{generate_keys, sign, verify};

#[cfg(all(test, feature = "native"))]
mod tests {
    use super::*;

    fn manifest(code: u32, min: u32) -> Manifest {
        Manifest {
            version_code: code,
            version_name: "1.0.0".into(),
            min_version_code: min,
            notes: String::new(),
            apk_url: "https://x/a.apk".into(),
            sha256: String::new(),
            size: 1,
        }
    }

    #[test]
    fn offers() {
        assert_eq!(decide(manifest(5, 1), 5), Offer::UpToDate);
        assert!(matches!(decide(manifest(5, 1), 4), Offer::Available(_)));
        assert!(matches!(decide(manifest(5, 4), 3), Offer::Required(_)));
        // A manifest that demands a version nobody published must not lock everyone out.
        assert_eq!(decide(manifest(5, 99), 5), Offer::UpToDate);
        assert_eq!(version_code("1.4.2"), Some(10402));
        assert_eq!(version_code("0.1.0-dev"), Some(100));
        assert_eq!(version_code("1.4"), None);
    }

    #[test]
    fn signatures() {
        let (secret, public) = generate_keys();
        let body = serde_json::to_vec(&manifest(5, 1)).unwrap();
        let sig = sign(&body, &secret).unwrap();
        assert_eq!(verify(&body, &sig, &public).unwrap(), manifest(5, 1));
        let mut tampered = body.clone();
        tampered[20] ^= 1;
        assert!(verify(&tampered, &sig, &public).is_err());
        assert!(verify(&body, &sig, &generate_keys().1).is_err());
        assert!(verify(&body, "nonsense", &public).is_err());
        let http = serde_json::to_vec(&Manifest {
            apk_url: "http://x/a.apk".into(),
            ..manifest(5, 1)
        })
        .unwrap();
        assert!(verify(&http, &sign(&http, &secret).unwrap(), &public).is_err());
    }
}
