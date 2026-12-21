//! Evaluator for the small JavaScript subset used in `depends_on` and friends.
//!
//! Frappe runs these with `eval` in the browser. Running server-supplied JavaScript in an app that
//! holds ERP credentials is not acceptable, so this is a parser and interpreter with no access to
//! anything but the document, its parent and a few read-only facts about the user.

use crate::value::{Doc, cint, flt, number, text, truthy};
use serde_json::{Value, json};

#[derive(Debug, Clone, PartialEq, thiserror::Error)]
pub enum ExprError {
    #[error("cannot parse expression: {0}")]
    Parse(String),
    #[error("not supported in expressions: {0}")]
    Unsupported(String),
}

type Res<T> = Result<T, ExprError>;

/// What an expression can see.
#[derive(Default, Clone, Copy)]
pub struct Scope<'a> {
    pub doc: Option<&'a Doc>,
    pub parent: Option<&'a Doc>,
    pub roles: &'a [String],
    pub user: &'a str,
    /// Today as `YYYY-MM-DD`.
    pub today: &'a str,
}

#[derive(Debug, Clone, PartialEq)]
enum Tok {
    Num(f64),
    Str(String),
    Ident(String),
    Op(&'static str),
}

// Longer operators come first, so `===` is not read as `==` `=`.
const OPS: [&str; 30] = [
    "===", "!==", "&&", "||", "??", "?.", "==", "!=", "<=", ">=", "=>", "!", "<", ">", "(", ")",
    "[", "]", "{", "}", ",", ".", "+", "-", "*", "/", "%", "?", ":", ";",
];

fn is_word(c: char) -> bool {
    c.is_alphanumeric() || c == '_' || c == '$'
}

fn lex(src: &str) -> Res<Vec<Tok>> {
    let mut out = Vec::new();
    let mut rest = src;
    while let Some(c) = rest.chars().next() {
        if c.is_whitespace() {
            rest = &rest[c.len_utf8()..];
        } else if c.is_ascii_digit() {
            let end = rest
                .find(|c: char| !(c.is_ascii_digit() || c == '.'))
                .unwrap_or(rest.len());
            out.push(Tok::Num(
                rest[..end]
                    .parse()
                    .map_err(|_| ExprError::Parse(rest[..end].into()))?,
            ));
            rest = &rest[end..];
        } else if is_word(c) {
            let end = rest.find(|c: char| !is_word(c)).unwrap_or(rest.len());
            out.push(Tok::Ident(rest[..end].into()));
            rest = &rest[end..];
        } else if matches!(c, '"' | '\'' | '`') {
            let (s, len) = lex_string(&rest[1..], c)?;
            out.push(Tok::Str(s));
            rest = &rest[1 + len..];
        } else {
            let op = OPS.iter().find(|o| rest.starts_with(**o));
            let op = op.ok_or_else(|| ExprError::Parse(format!("unexpected '{c}'")))?;
            out.push(Tok::Op(op));
            rest = &rest[op.len()..];
        }
    }
    Ok(out)
}

/// Text up to the closing quote, and how many bytes it took including that quote.
fn lex_string(src: &str, quote: char) -> Res<(String, usize)> {
    let mut s = String::new();
    let mut chars = src.char_indices();
    while let Some((i, ch)) = chars.next() {
        if ch == quote {
            return Ok((s, i + ch.len_utf8()));
        }
        if ch != '\\' {
            s.push(ch);
            continue;
        }
        match chars.next() {
            Some((_, 'n')) => s.push('\n'),
            Some((_, 't')) => s.push('\t'),
            Some((_, e)) => s.push(e),
            None => break,
        }
    }
    Err(ExprError::Parse("text without a closing quote".into()))
}

#[derive(Debug, Clone, PartialEq)]
enum Node {
    Lit(Value),
    Var(String),
    Array(Vec<Node>),
    Member(Box<Node>, String),
    Index(Box<Node>, Box<Node>),
    Call(Box<Node>, Vec<Node>),
    Lambda(String, Box<Node>),
    Not(Box<Node>),
    Neg(Box<Node>),
    TypeOf(Box<Node>),
    Bin(&'static str, Box<Node>, Box<Node>),
    Cond(Box<Node>, Box<Node>, Box<Node>),
}

/// Nesting limit, so a hostile expression cannot overflow the stack.
const MAX_DEPTH: usize = 64;

struct Parser {
    toks: Vec<Tok>,
    pos: usize,
    depth: usize,
}

fn precedence(op: &str) -> Option<u8> {
    Some(match op {
        "||" | "??" => 1,
        "&&" => 2,
        "==" | "!=" | "===" | "!==" => 3,
        "<" | ">" | "<=" | ">=" => 4,
        "+" | "-" => 5,
        "*" | "/" | "%" => 6,
        _ => return None,
    })
}

impl Parser {
    fn peek_op(&self) -> Option<&'static str> {
        match self.toks.get(self.pos) {
            Some(Tok::Op(o)) => Some(o),
            _ => None,
        }
    }

    fn eat(&mut self, op: &str) -> bool {
        let hit = self.peek_op() == Some(op);
        self.pos += usize::from(hit);
        hit
    }

    fn expect(&mut self, op: &str) -> Res<()> {
        if self.eat(op) {
            Ok(())
        } else {
            Err(ExprError::Parse(format!("expected '{op}'")))
        }
    }

    fn enter(&mut self) -> Res<()> {
        self.depth += 1;
        if self.depth > MAX_DEPTH {
            Err(ExprError::Parse("nested too deeply".into()))
        } else {
            Ok(())
        }
    }

    fn expr(&mut self) -> Res<Node> {
        self.enter()?;
        let mut node = self.binary(1)?;
        if self.eat("?") {
            let yes = self.expr()?;
            self.expect(":")?;
            let no = self.expr()?;
            node = Node::Cond(Box::new(node), Box::new(yes), Box::new(no));
        }
        self.depth -= 1;
        Ok(node)
    }

    fn binary(&mut self, min: u8) -> Res<Node> {
        let mut left = self.unary()?;
        while let Some(op) = self.peek_op() {
            let Some(p) = precedence(op).filter(|p| *p >= min) else {
                break;
            };
            self.pos += 1;
            let right = self.binary(p + 1)?;
            left = Node::Bin(op, Box::new(left), Box::new(right));
        }
        Ok(left)
    }

    fn unary(&mut self) -> Res<Node> {
        self.enter()?;
        let node = if self.eat("!") {
            Node::Not(Box::new(self.unary()?))
        } else if self.eat("-") {
            Node::Neg(Box::new(self.unary()?))
        } else if self.eat("+") {
            self.unary()?
        } else if self.toks.get(self.pos) == Some(&Tok::Ident("typeof".into())) {
            self.pos += 1;
            Node::TypeOf(Box::new(self.unary()?))
        } else {
            self.postfix()?
        };
        self.depth -= 1;
        Ok(node)
    }

    fn postfix(&mut self) -> Res<Node> {
        let mut node = self.primary()?;
        loop {
            let optional = self.eat("?.");
            if self.eat("[") {
                let i = self.expr()?;
                self.expect("]")?;
                node = Node::Index(Box::new(node), Box::new(i));
            } else if self.eat("(") {
                node = Node::Call(Box::new(node), self.list(")")?);
            } else if optional || self.eat(".") {
                let Some(Tok::Ident(name)) = self.toks.get(self.pos).cloned() else {
                    return Err(ExprError::Parse("expected a name after '.'".into()));
                };
                self.pos += 1;
                node = Node::Member(Box::new(node), name);
            } else {
                return Ok(node);
            }
        }
    }

    fn list(&mut self, close: &str) -> Res<Vec<Node>> {
        let mut out = Vec::new();
        while !self.eat(close) {
            out.push(self.expr()?);
            if !self.eat(",") {
                self.expect(close)?;
                break;
            }
        }
        Ok(out)
    }

    /// `x => …` or `(x) => …`
    fn lambda(&mut self) -> Res<Option<Node>> {
        let start = self.pos;
        let paren = self.eat("(");
        if let Some(Tok::Ident(name)) = self.toks.get(self.pos).cloned() {
            self.pos += 1;
            if (!paren || self.eat(")")) && self.eat("=>") {
                return Ok(Some(Node::Lambda(name, Box::new(self.expr()?))));
            }
        }
        self.pos = start;
        Ok(None)
    }

    fn primary(&mut self) -> Res<Node> {
        if let Some(l) = self.lambda()? {
            return Ok(l);
        }
        if self.eat("(") {
            let e = self.expr()?;
            self.expect(")")?;
            return Ok(e);
        }
        if self.eat("[") {
            return Ok(Node::Array(self.list("]")?));
        }
        let tok = self.toks.get(self.pos).cloned();
        self.pos += 1;
        Ok(match tok {
            Some(Tok::Num(n)) => Node::Lit(number(n)),
            Some(Tok::Str(s)) => Node::Lit(Value::String(s)),
            Some(Tok::Ident(i)) => match i.as_str() {
                "true" => Node::Lit(Value::Bool(true)),
                "false" => Node::Lit(Value::Bool(false)),
                "null" | "undefined" => Node::Lit(Value::Null),
                _ => Node::Var(i),
            },
            Some(Tok::Op(o)) => return Err(ExprError::Parse(format!("unexpected '{o}'"))),
            None => return Err(ExprError::Parse("ends too early".into())),
        })
    }
}

fn parse(src: &str) -> Res<Node> {
    let mut p = Parser {
        toks: lex(src)?,
        pos: 0,
        depth: 0,
    };
    let node = p.expr()?;
    while p.eat(";") {}
    if p.pos < p.toks.len() {
        return Err(ExprError::Parse("unexpected text at the end".into()));
    }
    Ok(node)
}

/// JavaScript `==`. `undefined` and `null` are both `Null` here.
fn loose_eq(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Null, Value::Null) => true,
        (Value::Null, _) | (_, Value::Null) => false,
        (Value::String(x), Value::String(y)) => x == y,
        (Value::Array(_) | Value::Object(_), _) | (_, Value::Array(_) | Value::Object(_)) => a == b,
        _ => matches!((to_number(a), to_number(b)), (Some(x), Some(y)) if x == y),
    }
}

/// JavaScript `===`, except that a missing field equals 0: Frappe's form always holds 0 for an
/// unset check or number, while the REST API may leave it out.
fn strict_eq(a: &Value, b: &Value) -> bool {
    match (a, b) {
        (Value::Null, Value::Number(n)) | (Value::Number(n), Value::Null) => {
            n.as_f64() == Some(0.0)
        }
        (Value::Number(x), Value::Number(y)) => x.as_f64() == y.as_f64(),
        _ => a == b,
    }
}

fn to_number(v: &Value) -> Option<f64> {
    match v {
        Value::Number(n) => n.as_f64(),
        Value::Bool(b) => Some(f64::from(u8::from(*b))),
        Value::String(s) if s.trim().is_empty() => Some(0.0),
        Value::String(s) => s.trim().parse().ok(),
        Value::Null => Some(0.0),
        _ => None,
    }
}

fn binary(op: &str, a: &Value, b: &Value) -> Value {
    let cmp = || match (a, b) {
        (Value::String(x), Value::String(y)) => Some(x.as_str().cmp(y.as_str())),
        _ => to_number(a)?.partial_cmp(&to_number(b)?),
    };
    match op {
        "==" => json!(loose_eq(a, b)),
        "!=" => json!(!loose_eq(a, b)),
        "===" => json!(strict_eq(a, b)),
        "!==" => json!(!strict_eq(a, b)),
        "<" => json!(cmp().is_some_and(|o| o.is_lt())),
        ">" => json!(cmp().is_some_and(|o| o.is_gt())),
        "<=" => json!(cmp().is_some_and(|o| o.is_le())),
        ">=" => json!(cmp().is_some_and(|o| o.is_ge())),
        "+" if a.is_string() || b.is_string() => json!(text(a) + &text(b)),
        "+" => number(flt(a) + flt(b)),
        "-" => number(flt(a) - flt(b)),
        "*" => number(flt(a) * flt(b)),
        "/" => number(flt(a) / flt(b)),
        "%" => number(flt(a) % flt(b)),
        _ => Value::Null,
    }
}

fn index_of(i: Option<usize>) -> Value {
    json!(i.and_then(|i| i64::try_from(i).ok()).unwrap_or(-1))
}

/// `a.b.c` as text when the node is a plain dotted path.
fn path(n: &Node) -> Option<String> {
    match n {
        Node::Var(v) => Some(v.clone()),
        Node::Member(o, m) => Some(format!("{}.{m}", path(o)?)),
        _ => None,
    }
}

struct Eval<'a> {
    scope: Scope<'a>,
    locals: Vec<(String, Value)>,
}

impl Eval<'_> {
    fn var(&self, name: &str) -> Res<Value> {
        if let Some((_, v)) = self.locals.iter().rev().find(|(n, _)| n == name) {
            return Ok(v.clone());
        }
        let obj = |d: Option<&Doc>| d.map_or(Value::Null, |d| Value::Object(d.clone()));
        match name {
            "doc" => Ok(obj(self.scope.doc)),
            "parent" => Ok(obj(self.scope.parent)),
            _ => Err(ExprError::Unsupported(name.into())),
        }
    }

    fn all(&mut self, nodes: &[Node]) -> Res<Vec<Value>> {
        nodes.iter().map(|n| self.eval(n)).collect()
    }

    fn eval(&mut self, n: &Node) -> Res<Value> {
        Ok(match n {
            Node::Lit(v) => v.clone(),
            Node::Var(v) => self.var(v)?,
            Node::Array(items) => Value::Array(self.all(items)?),
            Node::Member(o, m) => self.member(n, o, m)?,
            Node::Index(o, i) => {
                let (o, i) = (self.eval(o)?, self.eval(i)?);
                let hit = match &o {
                    Value::Array(a) => usize::try_from(cint(&i)).ok().and_then(|i| a.get(i)),
                    Value::Object(m) => m.get(&text(&i)),
                    _ => None,
                };
                hit.cloned().unwrap_or(Value::Null)
            }
            Node::Call(f, args) => self.call(f, args)?,
            Node::Lambda(..) => return Err(ExprError::Unsupported("function value".into())),
            Node::Not(x) => json!(!truthy(&self.eval(x)?)),
            Node::Neg(x) => number(-flt(&self.eval(x)?)),
            Node::TypeOf(x) => json!(match self.eval(x)? {
                Value::Null => "undefined",
                Value::Bool(_) => "boolean",
                Value::Number(_) => "number",
                Value::String(_) => "string",
                _ => "object",
            }),
            Node::Cond(c, a, b) => {
                let pick = if truthy(&self.eval(c)?) { a } else { b };
                self.eval(pick)?
            }
            Node::Bin(op, a, b) => {
                let left = self.eval(a)?;
                match *op {
                    "&&" if !truthy(&left) => left,
                    "||" if truthy(&left) => left,
                    "??" if !left.is_null() => left,
                    "&&" | "||" | "??" => self.eval(b)?,
                    _ => binary(op, &left, &self.eval(b)?),
                }
            }
        })
    }

    fn member(&mut self, whole: &Node, obj: &Node, name: &str) -> Res<Value> {
        if let Some(p) = path(whole) {
            match p.as_str() {
                "frappe.session.user" => return Ok(json!(self.scope.user)),
                "frappe.boot.developer_mode" => return Ok(json!(0)),
                _ if ["frappe.", "erpnext.", "cur_frm"]
                    .iter()
                    .any(|x| p.starts_with(x)) =>
                {
                    return Err(ExprError::Unsupported(p));
                }
                _ => {}
            }
        }
        let o = self.eval(obj)?;
        Ok(match (&o, name) {
            (Value::Array(a), "length") => json!(a.len()),
            (Value::String(s), "length") => json!(s.chars().count()),
            (Value::Object(m), _) => m.get(name).cloned().unwrap_or(Value::Null),
            _ => Value::Null,
        })
    }

    /// The few global functions the desk's expressions use. `None` when the name is not one.
    fn builtin(&self, name: &str, args: &[Value]) -> Option<Value> {
        let arg = |i: usize| args.get(i).unwrap_or(&Value::Null);
        let has_role = |r: &Value| {
            self.scope
                .roles
                .iter()
                .any(|x| Some(x.as_str()) == r.as_str())
        };
        Some(match name {
            "in_list" => json!(arg(0).as_array().is_some_and(|l| l.contains(arg(1)))),
            "has_common" => json!(match (arg(0), arg(1)) {
                (Value::Array(x), Value::Array(y)) => x.iter().any(|i| y.contains(i)),
                _ => false,
            }),
            "is_null" => json!(arg(0).is_null() || arg(0) == ""),
            "cint" => json!(cint(arg(0))),
            "flt" => number(flt(arg(0))),
            "cstr" | "__" => json!(text(arg(0))),
            "frappe.utils.html2text" => json!(crate::html::strip_html(&text(arg(0)))),
            "frappe.user.has_role" | "frappe.user_roles.includes" => json!(match arg(0) {
                Value::Array(rs) => rs.iter().any(has_role),
                r => has_role(r),
            }),
            "frappe.datetime.now_date"
            | "frappe.datetime.get_today"
            | "frappe.datetime.nowdate" => {
                json!(self.scope.today)
            }
            _ => return None,
        })
    }

    fn call(&mut self, f: &Node, args: &[Node]) -> Res<Value> {
        if let Some(p) = path(f)
            && (!p.contains('.') || p.starts_with("frappe.") || p.starts_with("erpnext."))
        {
            // Checked before the arguments run, so an unknown call has no effect at all.
            if self.builtin(&p, &[]).is_none() {
                return Err(ExprError::Unsupported(p));
            }
            let a = self.all(args)?;
            return self.builtin(&p, &a).ok_or(ExprError::Unsupported(p));
        }
        let Node::Member(obj, method) = f else {
            return Err(ExprError::Unsupported("call".into()));
        };
        let target = self.eval(obj)?;
        if let [Node::Lambda(param, body)] = args {
            return self.each(&target, method, param, body);
        }
        let a = self.all(args)?;
        let arg = a.first().unwrap_or(&Value::Null);
        // JavaScript throws when the value is missing. Here it simply does not match.
        let s = text(&target);
        Ok(match (method.as_str(), &target) {
            ("includes", Value::Array(l)) => json!(l.contains(arg)),
            ("includes", _) => json!(!target.is_null() && s.contains(&text(arg))),
            ("indexOf", Value::Array(l)) => index_of(l.iter().position(|x| x == arg)),
            ("indexOf", _) => index_of(s.find(&text(arg))),
            ("startsWith", _) => json!(s.starts_with(&text(arg))),
            ("endsWith", _) => json!(s.ends_with(&text(arg))),
            ("toLowerCase", _) => json!(s.to_lowercase()),
            ("toUpperCase", _) => json!(s.to_uppercase()),
            ("trim", _) => json!(s.trim()),
            ("split", _) => json!(s.split(&text(arg)).collect::<Vec<_>>()),
            ("pop", Value::Array(l)) => l.last().cloned().unwrap_or(Value::Null),
            (m, _) => return Err(ExprError::Unsupported(m.into())),
        })
    }

    fn each(&mut self, target: &Value, method: &str, param: &str, body: &Node) -> Res<Value> {
        let items = target.as_array().map_or(&[][..], Vec::as_slice);
        let mut hits = Vec::with_capacity(items.len());
        for item in items {
            self.locals.push((param.to_string(), item.clone()));
            let r = self.eval(body);
            self.locals.pop();
            hits.push(truthy(&r?));
        }
        let kept = || {
            items
                .iter()
                .zip(&hits)
                .filter(|(_, h)| **h)
                .map(|(v, _)| v.clone())
        };
        Ok(match method {
            "some" => json!(hits.contains(&true)),
            "every" => json!(!hits.contains(&false)),
            "find" => kept().next().unwrap_or(Value::Null),
            "filter" => Value::Array(kept().collect()),
            m => return Err(ExprError::Unsupported(m.into())),
        })
    }
}

/// Evaluate a `depends_on`-style value: `eval:<js>`, or a bare field name that must be truthy.
pub fn evaluate(src: &str, scope: Scope) -> Res<bool> {
    let src = src.trim();
    if let Some(js) = src.strip_prefix("eval:") {
        let node = parse(js)?;
        return Ok(truthy(
            &Eval {
                scope,
                locals: Vec::new(),
            }
            .eval(&node)?,
        ));
    }
    if src.starts_with("fn:") {
        return Err(ExprError::Unsupported("form script condition".into()));
    }
    // Frappe counts an empty child table as "no value" for the bare form.
    Ok(scope.doc.and_then(|d| d.get(src)).is_some_and(|v| match v {
        Value::Array(a) => !a.is_empty(),
        other => truthy(other),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ev(src: &str, doc: Value) -> Res<bool> {
        let roles = ["Stock User".to_string()];
        let parent = json!({"purpose": "Manufacture", "update_stock": 1});
        let scope = Scope {
            doc: doc.as_object(),
            parent: parent.as_object(),
            roles: &roles,
            user: "a@b.c",
            today: "2026-12-21",
        };
        evaluate(src, scope)
    }

    #[test]
    fn real_expressions() {
        let cases = [
            (true, "has_batch_no", json!({"has_batch_no": 1})),
            (false, "items", json!({"items": []})),
            (
                true,
                r#"eval:in_list(["Manufacture", "Repack"], doc.purpose) && doc.fg_completed_qty > 0"#,
                json!({"purpose": "Repack", "fg_completed_qty": 2}),
            ),
            (
                true,
                "eval:!['Table', 'Link'].includes(doc.fieldtype)",
                json!({"fieldtype": "Data"}),
            ),
            (
                true,
                "eval:doc.use_serial_batch_fields === 0 && parent.update_stock == 1",
                json!({}),
            ),
            (
                true,
                "eval:doc.items.every((item) => !item.dn_detail)",
                json!({"items": [{}, {"dn_detail": ""}]}),
            ),
            (
                false,
                "eval:doc.suppliers.some((item) => item.send_email)",
                json!({"suppliers": [{"send_email": 0}]}),
            ),
            (
                true,
                "eval:(doc.docstatus==1 && !doc.journal_entry && doc.schedule_date <= frappe.datetime.now_date())",
                json!({"docstatus": 1, "schedule_date": "2026-12-01"}),
            ),
            (
                true,
                "eval:[\"Int\"].indexOf(doc.fieldtype)!==-1",
                json!({"fieldtype": "Int"}),
            ),
            (
                true,
                "eval:doc.f.split('.').pop().toLowerCase() === 'csv'",
                json!({"f": "a.b.CSV"}),
            ),
            (
                true,
                "eval:doc.a ? doc.b == 'x' : false;",
                json!({"a": 1, "b": "x"}),
            ),
            (false, "eval:doc.operations?.length", json!({})),
            (true, "eval:frappe.user.has_role('Stock User')", json!({})),
            (
                true,
                "eval:doc.name == frappe.session.user",
                json!({"name": "a@b.c"}),
            ),
            (true, "eval:doc.qty == '5'", json!({"qty": 5})),
            (false, "eval:doc.x == 0", json!({"x": null})),
        ];
        for (want, src, doc) in cases {
            assert_eq!(ev(src, doc), Ok(want), "{src}");
        }
    }

    #[test]
    fn precedence_matches_javascript() {
        assert_eq!(
            ev("eval:doc.a || doc.b && doc.c", json!({"a": 1, "c": 0})),
            Ok(true)
        );
        for src in [
            "eval:1 + 2 * 3 == 7",
            "eval:!doc.a == true",
            "eval:10 - 3 - 2 == 5",
        ] {
            assert_eq!(ev(src, json!({})), Ok(true), "{src}");
        }
    }

    #[test]
    fn unknown_or_hostile_input_is_an_error_not_a_panic() {
        assert!(matches!(
            ev("eval:cur_frm.doc.x", json!({})),
            Err(ExprError::Unsupported(_))
        ));
        assert!(matches!(
            ev("eval:fetch('http://x')", json!({})),
            Err(ExprError::Unsupported(_))
        ));
        for bad in [
            "eval:",
            "eval:(",
            "eval:doc.",
            "eval:'a",
            "eval:a b",
            "eval:#",
            "eval:'é",
        ] {
            assert!(ev(bad, json!({})).is_err(), "{bad}");
        }
        assert!(ev(&format!("eval:{}1", "!".repeat(5000)), json!({})).is_err());
        assert!(ev(&format!("eval:{}1", "(".repeat(5000)), json!({})).is_err());
    }

    /// Every expression in Frappe and ERPNext v16 at the time of writing, extracted by
    /// `scripts/fixtures.py`. The few that need desk globals are listed in the assertion.
    #[test]
    fn parses_every_upstream_expression() {
        let all: Vec<String> =
            serde_json::from_str(include_str!("../tests/fixtures/expressions.json")).unwrap();
        assert!(all.len() > 900);
        let bad: Vec<_> = all.iter().filter(|e| parse(e).is_err()).collect();
        assert!(bad.is_empty(), "{bad:#?}");
        let unsupported: Vec<_> = all
            .iter()
            .filter(|e| {
                matches!(
                    ev(&format!("eval:{e}"), json!({"docstatus": 1})),
                    Err(ExprError::Unsupported(_))
                )
            })
            .collect();
        assert!(unsupported.len() <= 6, "{unsupported:#?}");
    }
}
