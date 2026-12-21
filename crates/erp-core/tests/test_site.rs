//! Optional integration test for a dedicated, disposable HTTPS Frappe v16 site.
//! No writes outside session creation. Never provide production credentials.
#![cfg(feature = "native")]
use erp_core::client::dispatch;
use serde_json::json;

#[tokio::test]
#[ignore = "requires an explicitly designated non-production Frappe site"]
async fn test_site_desk_metadata_and_list() {
    let get = |name| std::env::var(name).expect("Missing test site configuration");
    let site = erp_core::route::normalize_site(&get("ERP_TEST_SITE")).unwrap();
    let parsed = url::Url::parse(&site).unwrap();
    assert_eq!(parsed.scheme(), "https");
    assert_ne!(
        parsed.host_str().unwrap().trim_end_matches('.'),
        "erp.lumevo.in"
    );
    assert_eq!(get("ERP_TEST_CONFIRM"), format!("disposable:{site}"));
    let login=dispatch(&json!({"op":"password","site":site,"usr":get("ERP_TEST_USER"),"pwd":get("ERP_TEST_PASSWORD")})).await.unwrap();
    assert!(
        login["data"]["user"].is_string(),
        "Use a dedicated test account with Desk access."
    );
    let request = |path| json!({"op":"request","site":site,"session":login["session"],"method":"GET","path":path});
    let meta = dispatch(&request("/api/v2/doctype/Item/meta"))
        .await
        .unwrap();
    assert_eq!(meta["data"]["data"]["name"], "Item");
    let items = dispatch(&request("/api/v2/document/Item?limit=2"))
        .await
        .unwrap();
    assert!(items["data"]["data"].is_array());
}
