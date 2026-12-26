//! Every text the Android app passes to `tr()` must be in `locales/template.csv`, or nobody can
//! translate it.

use std::path::Path;

/// The literal that opens `source`, unescaped the way the template writes it.
fn literal(source: &str) -> String {
    let mut out = String::new();
    let mut chars = source.chars();
    while let Some(c) = chars.next() {
        match c {
            '"' => break,
            '\\' => match chars.next() {
                Some('n') => out.push_str("\\n"),
                Some(c) => out.push(c),
                None => break,
            },
            c => out.push(c),
        }
    }
    out
}

#[test]
fn every_app_text_is_in_the_template() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let template = std::fs::read_to_string(root.join("locales/template.csv")).unwrap();
    let app = root.join("android/app/src/main/java/in/lumevo/erp");
    let mut missing = Vec::new();
    let mut found = 0;
    for file in std::fs::read_dir(app).unwrap() {
        let source = std::fs::read_to_string(file.unwrap().path()).unwrap();
        for (at, _) in source.match_indices("tr(\"") {
            // Only `tr(` itself, not a longer name that ends in it, such as `str(`.
            if source[..at].ends_with(|c: char| c.is_alphanumeric() || c == '_') {
                continue;
            }
            found += 1;
            let text = literal(&source[at + 4..]);
            let row = format!("\"{}\",", text.replace('"', "\"\""));
            if !template.lines().any(|line| line.starts_with(&row)) {
                missing.push(text);
            }
        }
    }
    assert!(found > 500, "only {found} texts found");
    assert!(
        missing.is_empty(),
        "not in locales/template.csv: {missing:#?}"
    );
}

/// The `{0}`, `{1}`… a text takes, in any order.
fn slots(text: &str) -> Vec<&str> {
    let mut slots: Vec<_> = text
        .match_indices('{')
        .filter_map(|(at, _)| text.get(at..at + 3).filter(|s| s.ends_with('}')))
        .collect();
    slots.sort_unstable();
    slots
}

#[test]
fn every_language_keeps_the_rows_and_slots_of_the_template() {
    let locales = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../locales");
    let template = std::fs::read_to_string(locales.join("template.csv")).unwrap();
    let keys: Vec<_> = template
        .lines()
        .map(|l| l.strip_suffix(",\"\"").unwrap())
        .collect();
    for file in std::fs::read_dir(&locales).unwrap() {
        let path = file.unwrap().path();
        if path.ends_with("template.csv") {
            continue;
        }
        let text = std::fs::read_to_string(&path).unwrap();
        assert_eq!(text.lines().count(), keys.len(), "{path:?}");
        for (row, key) in text.lines().zip(&keys) {
            let said = row
                .strip_prefix(key)
                .unwrap_or_else(|| panic!("{path:?}: {row}"));
            assert_eq!(slots(key), slots(said), "{path:?}: {row}");
        }
    }
}
