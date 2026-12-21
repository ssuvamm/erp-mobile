//! Narrow JSON interface between the Android views and the portable ERP engine.
use erp_core::{
    ApiError, Doc, ErrorKind, Result,
    boot::Boot,
    filters::{Filter, ListQuery},
    form::{self, Context, Rights},
    meta::{self, MetaBundle},
    report, route, update,
};
use jni::{
    JNIEnv,
    objects::{JObject, JString},
    sys::jstring,
};
use serde_json::{Value, json};
use std::sync::OnceLock;

fn invalid(s: &str) -> ApiError {
    ApiError::new(ErrorKind::Validation, s)
}
fn form_data(i: &Value) -> Result<Value> {
    let bundle: MetaBundle =
        serde_json::from_value(i["meta"].clone()).map_err(|e| ApiError::parse("metadata", e))?;
    let boot: Boot =
        serde_json::from_value(i["boot"].clone()).map_err(|e| ApiError::parse("profile", e))?;
    let now = i["now"].as_str().unwrap_or_default();
    let ctx = Context {
        boot: &boot,
        meta: &bundle.meta,
        rights: Rights::from_value(&i["rights"]),
        today: now.get(..10).unwrap_or_default(),
    };
    let d = i["doc"].as_object().cloned().unwrap_or_default();
    let doc = match i["mode"].as_str().unwrap_or_default() {
        "new" => {
            let mut doc = form::new_doc(&bundle.meta, &boot, now, "new-mobile");
            doc.extend(d);
            doc
        }
        mode @ ("duplicate" | "amend") => {
            form::copy_doc(&bundle, &d, "new-mobile", mode == "amend")
        }
        "save" => form::for_save(&d),
        _ => d,
    };
    let states = |meta: &meta::Meta, row: &Doc, parent: Option<&Doc>| {
        let mut fields = Doc::new();
        for f in &meta.fields {
            let s = ctx.state(f, row, parent);
            fields.insert(
                f.fieldname.clone(),
                json!({"visible":s.visible,"required":s.required,"read_only":s.read_only}),
            );
        }
        fields
    };
    let mut children = Doc::new();
    for f in bundle.meta.fields.iter().filter(|f| f.is_table()) {
        if let Some(child) = bundle.child(&f.options) {
            children.insert(
                f.fieldname.clone(),
                json!(
                    form::rows(&doc, &f.fieldname)
                        .map(|r| states(child, r, Some(&doc)))
                        .collect::<Vec<_>>()
                ),
            );
        }
    }
    Ok(
        json!({"doc":doc,"states":states(&bundle.meta,&doc,None),"children":children,"missing":ctx.missing(&bundle,&doc)}),
    )
}
fn run(i: &Value) -> Result<Value> {
    let s = |k: &str| i[k].as_str().unwrap_or_default();
    let data = match s("op") {
        "normalize" => {
            let site = route::normalize_site(s("value")).map_err(invalid)?;
            if !site.starts_with("https://") {
                return Err(invalid("Use a secure HTTPS site."));
            }
            json!({"site":site})
        }
        "route" => {
            let boot: Boot = serde_json::from_value(i["boot"].clone())
                .map_err(|e| ApiError::parse("profile", e))?;
            json!({"route":route::Route::from_desk_link(s("url"),s("site"),&boot.can_read,&boot.workspaces())})
        }
        "verify" => json!(update::verify(
            s("body").as_bytes(),
            s("signature"),
            s("key")
        )?),
        "meta" => {
            let r = &i["response"];
            let raw = r
                .get("docs")
                .or_else(|| r.get("data"))
                .or_else(|| r.get("message"))
                .unwrap_or(r);
            let docs = raw.as_array().cloned().unwrap_or_else(|| vec![raw.clone()]);
            let bundle =
                MetaBundle::from_docs(docs).map_err(|e| ApiError::parse("field definitions", e))?;
            if bundle.meta.name.is_empty()
                || (!s("doctype").is_empty() && bundle.meta.name != s("doctype"))
            {
                return Err(invalid("Wrong document type."));
            }
            json!(bundle)
        }
        "form" => form_data(i)?,
        "report" => json!(report::Table::from_response(&i["response"])),
        "filters" => {
            json!({"fields":report::parse_filters(s("script"),report::Now{today:s("today"),defaults:i["defaults"].as_object().unwrap_or(&Doc::new())})})
        }
        "list" => {
            let m: meta::Meta = serde_json::from_value(i["meta"].clone())
                .map_err(|e| ApiError::parse("field definitions", e))?;
            let (mut sort_field, mut sort_dir) = m.default_sort();
            if ["name", "modified", "creation"].contains(&s("sort"))
                || m.field(s("sort")).is_some_and(|f| f.is_column())
            {
                sort_field = s("sort").into();
                sort_dir = s("dir").into()
            }
            let q = ListQuery {
                doctype: m.name.clone(),
                fields: m
                    .list_query_fields()
                    .into_iter()
                    .filter(|f| f != "_comment_count")
                    .collect(),
                filters: Filter::parse_all(&i["filters"]),
                search: s("query").into(),
                search_fields: m.search_columns(),
                sort_field,
                sort_dir,
                start: i["start"].as_u64().unwrap_or(0) as usize,
                limit: 40,
            };
            let params = |p: Vec<(&str, String)>| {
                p.into_iter()
                    .map(|(k, v)| (k.to_string(), Value::String(v)))
                    .collect::<Doc>()
            };
            json!({"params":params(q.list_params()),"count":params(q.count_params()),"columns":m.list_columns(),"standard":m.standard_filters()})
        }
        "realtime" => return runtime()?.block_on(erp_core::realtime::listen(i)),
        _ => return runtime()?.block_on(erp_core::cache::dispatch(i)),
    };
    Ok(json!({"data":data}))
}
fn runtime() -> Result<&'static tokio::runtime::Runtime> {
    static RT: OnceLock<std::io::Result<tokio::runtime::Runtime>> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
    })
    .as_ref()
    .map_err(ApiError::storage)
}
fn bridge(input: &str) -> String {
    std::panic::catch_unwind(|| {
        let result = serde_json::from_str(input)
            .map_err(|_| invalid("Invalid request."))
            .and_then(|i| run(&i));
        result.unwrap_or_else(|e| json!({"error":e})).to_string()
    })
    .unwrap_or_else(|_| json!({"error":invalid("This action could not be completed.")}).to_string())
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_in_lumevo_erp_Native_dispatch(
    mut env: JNIEnv,
    _obj: JObject,
    input: JString,
) -> jstring {
    let Ok(message) = env.get_string(&input) else {
        return std::ptr::null_mut();
    };
    let result = bridge(&String::from(message));
    env.new_string(result)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn real_schemas_reach_mobile_views() {
        for (dt, fixture) in [
            (
                "Item",
                include_str!("../../erp-core/tests/fixtures/item.json"),
            ),
            (
                "BOM",
                include_str!("../../erp-core/tests/fixtures/bom.json"),
            ),
            (
                "Work Order",
                include_str!("../../erp-core/tests/fixtures/work_order.json"),
            ),
            (
                "Job Card",
                include_str!("../../erp-core/tests/fixtures/job_card.json"),
            ),
            (
                "Stock Entry",
                include_str!("../../erp-core/tests/fixtures/stock_entry.json"),
            ),
            (
                "Sales Invoice",
                include_str!("../../erp-core/tests/fixtures/sales_invoice.json"),
            ),
        ] {
            let docs: Value = serde_json::from_str(fixture).unwrap();
            let bundle =
                &run(&json!({"op":"meta","response":{"docs":docs},"doctype":dt})).unwrap()["data"];
            let form=run(&json!({"op":"form","mode":"new","meta":bundle,"rights":{"create":true},"boot":{},"now":"2026-12-21 08:00:00"})).unwrap();
            assert_eq!(form["data"]["doc"]["doctype"], dt);
            assert!(form["data"]["states"].as_object().unwrap().len() > 5);
            if dt == "Sales Invoice" {
                assert!(form["data"]["children"]["items"].is_array())
            }
            assert!(run(&json!({"op":"list","meta":bundle["meta"]})).unwrap()["data"]["params"]["fields"].is_string());
        }
    }
}
