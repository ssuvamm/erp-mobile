//! Helpers for Frappe's loosely typed JSON: `0`/`1` flags, numbers sent as strings, nulls.

use serde::{Deserialize, Deserializer};
use serde_json::{Map, Value};

/// A Frappe document as the server sends it.
pub type Doc = Map<String, Value>;

/// JavaScript truthiness, which `depends_on` expressions rely on.
pub fn truthy(v: &Value) -> bool {
    match v {
        Value::Null => false,
        Value::Bool(b) => *b,
        Value::Number(n) => n.as_f64().is_some_and(|f| f != 0.0),
        Value::String(s) => !s.is_empty(),
        Value::Array(_) | Value::Object(_) => true,
    }
}

/// Frappe's `flt`: anything that is not a number is 0.
pub fn flt(v: &Value) -> f64 {
    match v {
        Value::Number(n) => n.as_f64().unwrap_or(0.0),
        Value::Bool(b) => f64::from(u8::from(*b)),
        Value::String(s) => s.trim().replace(',', "").parse().unwrap_or(0.0),
        _ => 0.0,
    }
}

pub fn cint(v: &Value) -> i64 {
    flt(v).trunc() as i64
}

/// Display text without JSON quoting. Whole floats print without `.0`.
pub fn text(v: &Value) -> String {
    match v {
        Value::Null => String::new(),
        Value::String(s) => s.clone(),
        Value::Bool(b) => i32::from(*b).to_string(),
        Value::Number(n) => match n.as_f64() {
            Some(f) if n.is_f64() && f.fract() == 0.0 && f.abs() < 1e15 => format!("{f:.0}"),
            _ => n.to_string(),
        },
        other => other.to_string(),
    }
}

pub fn get_text(doc: &Doc, key: &str) -> String {
    doc.get(key).map(text).unwrap_or_default()
}

pub fn number(f: f64) -> Value {
    if f.fract() == 0.0 && f.abs() < 9e15 {
        Value::from(f as i64)
    } else {
        serde_json::Number::from_f64(f).map_or(Value::Null, Value::Number)
    }
}

pub(crate) fn de_bool<'de, D: Deserializer<'de>>(d: D) -> Result<bool, D::Error> {
    let v = Value::deserialize(d)?;
    Ok(match &v {
        Value::String(s) => !matches!(s.trim(), "" | "0"),
        other => truthy(other),
    })
}

pub(crate) fn de_text<'de, D: Deserializer<'de>>(d: D) -> Result<String, D::Error> {
    Ok(text(&Value::deserialize(d)?))
}

pub(crate) fn de_int<'de, D: Deserializer<'de>>(d: D) -> Result<i64, D::Error> {
    Ok(cint(&Value::deserialize(d)?))
}

/// Null or a non-array becomes an empty list instead of failing the whole document.
pub(crate) fn de_vec<'de, D, T>(d: D) -> Result<Vec<T>, D::Error>
where
    D: Deserializer<'de>,
    T: serde::de::DeserializeOwned,
{
    match Value::deserialize(d)? {
        Value::Array(items) => items
            .into_iter()
            .map(|v| serde_json::from_value(v).map_err(serde::de::Error::custom))
            .collect(),
        _ => Ok(Vec::new()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn loose_numbers() {
        assert_eq!(flt(&json!("1,234.5")), 1234.5);
        assert_eq!(flt(&json!(null)), 0.0);
        assert_eq!(cint(&json!("3.9")), 3);
        assert_eq!(text(&json!(5.0)), "5");
        assert_eq!(text(&json!(5.25)), "5.25");
        assert_eq!(number(2.0), json!(2));
    }
}
