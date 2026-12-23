# Security

ERP Mobile holds a sign-in to a business system, so security reports come before everything else.

## Reporting a problem

[Report it privately on GitHub](https://github.com/ssuvamm/erp-mobile/security/advisories/new). Please do not open a public issue. Say what someone could do with it, how to repeat it, and which version you used. Never include real passwords, tokens or business data; the sample workshop or the [throwaway server](CONTRIBUTING.md#a-throwaway-erpnext-server) is enough.

This is a small volunteer project without fixed response times. You will get an answer, credit if you want it, and a note in the changes once it is fixed.

## Which versions get fixes

The newest release. The app offers updates by itself.

## What counts

- Reading or changing data without the user's permission, on the phone or on the way to the server
- Getting at saved sign-ins, saved documents or waiting drafts
- Installing an update that was not signed by this project
- The app sending something it should not, or doing it twice

Problems in ERPNext or Frappe themselves go to [Frappe](https://frappe.io/security). What the app stores and sends is described in [Privacy](docs/PRIVACY.md).
