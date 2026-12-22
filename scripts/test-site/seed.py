"""Made-up data for the throwaway test site. Run through seed.sh, never against a real site."""
import os

os.chdir("/home/frappe/frappe-bench/sites")
import frappe
from frappe.utils import add_days, nowdate

frappe.init(site="test.localhost")
frappe.connect()
frappe.set_user("Administrator")
year = nowdate()[:4]

if not frappe.db.exists("Company", "Example Motor Works"):
    from frappe.desk.page.setup_wizard.setup_wizard import setup_complete

    setup_complete({
        "language": "English", "country": "India", "timezone": "Asia/Kolkata", "currency": "INR",
        "full_name": "Sam Patel", "email": "sam@example.com", "password": "sam-test-1", "company_name": "Example Motor Works",
        "company_abbr": "EMW", "chart_of_accounts": "Standard", "fy_start_date": f"{year}-01-01", "fy_end_date": f"{year}-12-31",
        "bank_account": "Example Bank", "enable_telemetry": 0, "setup_demo": 0,
    })
    frappe.db.commit()


def make(doctype, known=None, submit=False, **values):
    """Create a document once, so the script can run again."""
    if known and frappe.db.exists(doctype, known):
        return frappe.get_doc(doctype, known)
    doc = frappe.get_doc({"doctype": doctype, **values}).insert(ignore_permissions=True)
    if submit:
        doc.submit()
    return doc


company = "Example Motor Works"
stores = frappe.db.get_value("Warehouse", {"company": company, "warehouse_name": "Stores"})
for name, group in (("Ridgeline Motorcycles", "Commercial"), ("Harbour Bikes", "Individual")):
    make("Customer", name, customer_name=name, customer_group=group, territory="India")
make("Supplier", "Bright Components", supplier_name="Bright Components", supplier_group="Distributor")
for code, name, rate in (("AUX-12", "12 W driving light", 2400), ("LENS-A", "Amber lens cover", 180), ("HRN-01", "Wiring harness", 950.55)):
    make("Item", code, item_code=code, item_name=name, item_group="Products", stock_uom="Nos", is_stock_item=1)
    if not frappe.db.exists("Item Price", {"item_code": code, "price_list": "Standard Selling"}):
        make("Item Price", item_code=code, price_list="Standard Selling", price_list_rate=rate)
        make("Item Price", item_code=code, price_list="Standard Buying", price_list_rate=rate * 0.6)
frappe.db.set_value("Item", "LENS-A", "inspection_required_before_purchase", 1)
if not frappe.db.exists("Stock Entry", {"docstatus": 1}):
    make("Stock Entry", submit=True, stock_entry_type="Material Receipt", company=company, items=[
        {"item_code": code, "qty": 500, "t_warehouse": stores, "basic_rate": 100} for code in ("LENS-A", "HRN-01", "AUX-12")])
if not frappe.db.exists("BOM", {"item": "AUX-12"}):
    for f in frappe.get_meta("Manufacturing Settings").fields:
        if f.fieldtype == "Check" and "Operations" in (f.label or "") and "Enable" in f.label:
            frappe.db.set_single_value("Manufacturing Settings", f.fieldname, 1)
    make("Workstation", "Bench 1", workstation_name="Bench 1", hour_rate=100)
    make("Operation", "Assembly", name="Assembly", workstation="Bench 1")
    make("BOM", submit=True, item="AUX-12", company=company, quantity=1, with_operations=1, is_default=1, items=[
        {"item_code": "LENS-A", "qty": 1}, {"item_code": "HRN-01", "qty": 1}],
        operations=[{"operation": "Assembly", "workstation": "Bench 1", "time_in_mins": 10}])
# Someone who only works on the shop floor.
if not frappe.db.exists("User", "floor@example.com"):
    make("User", email="floor@example.com", first_name="Flora", send_welcome_email=0, new_password="floor-test-1", roles=[{"role": "Manufacturing User"}, {"role": "Stock User"}])
# Mail stays in the queue: the scheduler is off and nothing listens there.
if not frappe.db.exists("Email Account", "Test"):
    frappe.get_doc({"doctype": "Email Account", "name": "Test", "email_account_name": "Test", "email_id": "erp@example.com", "enable_outgoing": 1,
        "default_outgoing": 1, "smtp_server": "127.0.0.1", "no_smtp_authentication": 1}).db_insert()
if not frappe.db.exists("Workflow", "Request approval"):
    for state in ("Draft", "Approved", "Rejected"):
        make("Workflow State", state, workflow_state_name=state)
    for action in ("Approve", "Reject"):
        make("Workflow Action Master", action, workflow_action_name=action)
    make("Workflow", workflow_name="Request approval", document_type="Material Request", is_active=1, workflow_state_field="workflow_state",
        states=[{"state": "Draft", "doc_status": "0", "allow_edit": "All"}, {"state": "Approved", "doc_status": "1", "allow_edit": "All"}, {"state": "Rejected", "doc_status": "0", "allow_edit": "All"}],
        transitions=[{"state": "Draft", "action": "Approve", "next_state": "Approved", "allowed": "System Manager", "allow_self_approval": 1},
            {"state": "Draft", "action": "Reject", "next_state": "Rejected", "allowed": "System Manager", "allow_self_approval": 1}])
frappe.db.commit()
have = frappe.db.count("Item")
for i in range(have, 1200):
    make("Item", f"PART-{i:04}", item_code=f"PART-{i:04}", item_name=f"Spare part number {i}", item_group="Raw Material", stock_uom="Nos", is_stock_item=0)
    if i % 100 == 0:
        frappe.db.commit()
frappe.db.commit()
print("Seeded:", {d: frappe.db.count(d) for d in ("Item", "Customer", "BOM", "Stock Entry")}, "stores:", stores)
