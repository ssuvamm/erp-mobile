//! Release helper. Keep the wire format and signing code shared with the phone.
#[cfg(not(feature = "native"))]
fn main() {
    panic!("The manifest tool requires the native feature");
}

#[cfg(feature = "native")]
fn main() -> Result<(), Box<dyn std::error::Error>> {
    use erp_core::update::{Manifest, generate_keys, hex, sign, verify};
    use sha2::{Digest, Sha256};
    use std::env;
    use std::fs::{self, File, OpenOptions};
    use std::io::{Read, Write};
    use std::path::Path;

    let args: Vec<_> = env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>().as_slice() {
        ["keygen", path] => {
            let mut options = OpenOptions::new();
            options.write(true).create_new(true);
            #[cfg(unix)]
            {
                use std::os::unix::fs::OpenOptionsExt;
                options.mode(0o600);
            }
            let mut file = options.open(path)?;
            let (secret, public) = generate_keys();
            writeln!(file, "{secret}")?;
            println!("{public}");
        }
        ["code", version] => println!("{}", release_code(version)?),
        ["sign", version, minimum, apk, url, notes, output] => {
            let version_code = release_code(version)?;
            let min_version_code = minimum.parse::<u32>()?;
            if min_version_code > version_code {
                return Err("Minimum version exceeds release version".into());
            }
            if url::Url::parse(url)?.scheme() != "https" {
                return Err("APK URL must use HTTPS".into());
            }
            let mut file = File::open(apk)?;
            let mut digest = Sha256::new();
            let mut buffer = [0; 65536];
            let mut size = 0_u64;
            loop {
                let count = file.read(&mut buffer)?;
                if count == 0 {
                    break;
                }
                digest.update(&buffer[..count]);
                size += count as u64;
            }
            if size == 0 {
                return Err("Empty APK".into());
            }
            let manifest = Manifest {
                version_code,
                version_name: version.to_string(),
                min_version_code,
                notes: fs::read_to_string(notes)?,
                apk_url: url.to_string(),
                sha256: hex(&digest.finalize()),
                size,
            };
            let body = serde_json::to_vec(&manifest)?;
            if body.len() > 65536 {
                return Err("Manifest exceeds 64 KiB. Shorten the release notes.".into());
            }
            let signature = sign(&body, &env::var("UPDATE_SIGNING_KEY")?)?;
            verify(&body, &signature, &env::var("UPDATE_KEY")?)?;
            let output = Path::new(output);
            fs::create_dir_all(output)?;
            fs::write(output.join("manifest.json"), body)?;
            fs::write(output.join("manifest.json.sig"), signature)?;
        }
        _ => return Err("Usage: manifest keygen SECRET_FILE | code X.Y.Z | sign X.Y.Z MIN_CODE APK HTTPS_URL NOTES_FILE OUTPUT_DIR".into()),
    }
    Ok(())
}

#[cfg(feature = "native")]
fn release_code(version: &str) -> Result<u32, &'static str> {
    // Only canonical stable tags are allowed. Pre-releases would reuse the same code.
    const INVALID: &str = "Expected X.Y.Z with major < 200000, minor and patch < 100, code > 0";
    if version.split('.').any(|part| {
        part.is_empty()
            || part.len() > 6
            || (part.len() > 1 && part.starts_with('0'))
            || !part.bytes().all(|c| c.is_ascii_digit())
    }) {
        return Err(INVALID);
    }
    if version
        .split('.')
        .next()
        .and_then(|s| s.parse::<u32>().ok())
        .is_none_or(|n| n >= 200_000)
    {
        return Err(INVALID);
    }
    erp_core::update::version_code(version)
        .filter(|code| *code > 0)
        .ok_or(INVALID)
}

#[cfg(all(test, feature = "native"))]
#[test]
fn release_tags_have_unambiguous_codes() {
    assert_eq!(release_code("1.4.2"), Ok(10402));
    assert_eq!(release_code("199999.99.99"), Ok(1_999_999_999));
    for invalid in [
        "0.0.0",
        "1.4",
        "01.4.2",
        "1.4.2-rc1",
        "1.4.2+1",
        "1.100.0",
        "1.0.100",
        "200000.0.0",
        "999999.0.0",
        "4294967295.0.0",
    ] {
        assert!(release_code(invalid).is_err(), "{invalid}");
    }
}
