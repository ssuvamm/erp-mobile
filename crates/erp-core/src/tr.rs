//! The words the app ships for what a site's own dictionary does not translate.
//! Each language is a file like `locales/template.csv`: the English text, then the translation.

use serde_json::{Map, Value};

/// One line per language added: `("de", include_str!("../../../locales/de.csv"))`.
const LANGUAGES: &[(&str, &str)] = &[("ar", include_str!("../../../locales/ar.csv"))];

/// Our words for `lang`, with the site's own words over them.
pub fn merged(lang: &str, site: Value) -> Value {
    // `pt-BR` falls back to `pt`.
    let parent = lang.split('-').next().unwrap_or_default();
    let mut words = Map::new();
    for code in [parent, lang] {
        if let Some((_, file)) = LANGUAGES.iter().find(|(c, _)| *c == code) {
            words.extend(parse(file));
        }
    }
    if let Value::Object(site) = site {
        words.extend(site);
    }
    Value::Object(words)
}

/// Rows of two quoted fields, `""` for a quote and `\n` for a new line. Rows without a
/// translation are left out.
fn parse(file: &str) -> Map<String, Value> {
    file.lines()
        .filter_map(|line| {
            let row = line.trim_end().strip_prefix('"')?.strip_suffix('"')?;
            let (key, said) = row.split_once("\",\"")?;
            let plain = |s: &str| s.replace("\"\"", "\"").replace("\\n", "\n");
            (!said.is_empty()).then(|| (plain(key), Value::String(plain(said))))
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn rows_are_read_and_the_site_wins() {
        let ours =
            parse("\"Save\",\"Sichern\"\r\n\"Say \"\"hi\"\"\",\"a\\nb\"\n\"Empty\",\"\"\nbroken\n");
        assert_eq!(
            Value::Object(ours),
            json!({"Save":"Sichern","Say \"hi\"":"a\nb"})
        );
        assert_eq!(
            merged("de", json!({"Save":"Speichern"})),
            json!({"Save":"Speichern"})
        );
        assert_eq!(
            parse(include_str!("../../../locales/template.csv")).len(),
            0
        );
        // A regional variant gets the parent language's words.
        assert_eq!(merged("ar-SA", json!({}))["Save"], "حفظ");
    }
}
