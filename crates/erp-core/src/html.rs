//! Reading Frappe's HTML-flavoured text safely.

fn decode_entity(e: &str) -> Option<char> {
    Some(match e {
        "amp" => '&',
        "lt" => '<',
        "gt" => '>',
        "quot" => '"',
        "apos" => '\'',
        "nbsp" => ' ',
        "rarr" => '→',
        "ndash" => '–',
        "mdash" => '—',
        "hellip" => '…',
        "#8377" => '₹',
        _ => {
            let n = e.strip_prefix('#')?;
            let code = match n.strip_prefix(['x', 'X']) {
                Some(hex) => u32::from_str_radix(hex, 16).ok()?,
                None => n.parse().ok()?,
            };
            char::from_u32(code)?
        }
    })
}

/// Plain text of an HTML fragment: tags removed, entities decoded, blocks kept on their own lines.
/// A `<` that does not start a tag ("qty < 5") is kept.
pub fn strip_html(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut rest = s;
    while let Some(c) = rest.chars().next() {
        let after = &rest[c.len_utf8()..];
        match c {
            '<' if after.starts_with(|c: char| c.is_ascii_alphabetic() || c == '/' || c == '!') => {
                let Some(end) = after.find('>') else { break };
                let tag = after[..end].trim_start_matches('/').to_ascii_lowercase();
                let name: String = tag
                    .chars()
                    .take_while(char::is_ascii_alphanumeric)
                    .collect();
                rest = &after[end + 1..];
                match name.as_str() {
                    // Their contents are not text.
                    "script" | "style" if !after.starts_with('/') => {
                        let close = format!("</{name}");
                        let at = rest.to_ascii_lowercase().find(&close);
                        rest = at.map_or("", |i| &rest[i..]);
                    }
                    "br" | "p" | "div" | "li" | "tr" | "h1" | "h2" | "h3" | "h4" | "ul" | "ol" => {
                        if !out.is_empty() && !out.ends_with('\n') {
                            out.push('\n');
                        }
                    }
                    _ => {}
                }
                continue;
            }
            '&' => {
                let decoded = after
                    .find(';')
                    .filter(|i| *i <= 8)
                    .and_then(|i| decode_entity(&after[..i]).map(|ch| (ch, i)));
                if let Some((ch, i)) = decoded {
                    out.push(ch);
                    rest = &after[i + 1..];
                    continue;
                }
                out.push('&');
            }
            _ => out.push(c),
        }
        rest = after;
    }
    out.lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .collect::<Vec<_>>()
        .join("\n")
}

pub fn escape(s: &str) -> String {
    s.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips() {
        assert_eq!(
            strip_html("<p>Hello&nbsp;<b>world</b></p><p>2 &lt; 3</p>"),
            "Hello world\n2 < 3"
        );
        assert_eq!(strip_html("qty < 5 & more"), "qty < 5 & more");
        assert_eq!(strip_html("a<script>alert('x')</script>b"), "ab");
        assert_eq!(strip_html("<b>unfinished"), "unfinished");
        assert_eq!(strip_html("&#8377; &#x41;"), "₹ A");
    }
}
