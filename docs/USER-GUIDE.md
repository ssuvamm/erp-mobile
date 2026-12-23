# Quick guide

1. **Sign in.** Type the address you use for ERPNext in a browser and tap **Continue**. If your administrator gave you a setup code, tap the QR icon and scan it. Codes from an authenticator app work too.
2. **Find things.** Home shows your modules by app, like the desk. Tap a module for its lists and reports. The search bar finds documents, lists and reports as you type.
3. **Lists.** Tap a status above the list to narrow it. The filter icon has the rest, and the words above the list on the right change the order. Tap the title to jump to another list in the same module. Hold a document to select it, tap others to add them, and **Actions** does something with all of them: submit, approve, change a field, assign, print and more.
4. **Documents.** You see what is filled in; **Show empty fields** reveals the rest. **Linked** shows related documents, **Activity** shows comments, files and changes. The arrow at the end of the tabs lists all of them. Print is at the top. The menu next to it has email, tags, sharing, holding or closing an order, and renaming. In a submitted order or quotation, **Change items** there changes quantities, prices, dates and rows.
5. **Changes.** The app starts read only. Turn on **Profile → Allow changes** to create and edit with your own ERPNext permissions. **Edit** opens the form, **Submit** posts it. A line above the buttons counts the required fields that are still empty; tap it to go to the first one.
6. **Shop floor.** The **Work** tab shows a job you have running, what is assigned to you, and tools for job cards with a timer, work orders, stock by warehouse, approvals and attendance. The buttons for the work itself are at the bottom; editing and submitting are in the menu. The barcode icon in the search bar on Home scans items, batches, serial numbers and warehouses.
7. **No connection.** What you opened before is still readable, and a yellow line tells you it is a saved copy. New drafts wait under **Profile → Waiting to send** and leave when you are back online. Tap one to go on editing it. Submitting always needs a connection. If someone changed the document meanwhile, their version stays, and you choose there whether to put yours over it.
8. **Comfort.** **Profile** has **Text size**, from small to largest, and **Appearance**, for light, dark or the same as the phone.
9. **Links.** Share a desk link from a chat or browser and choose **Open in ERP Mobile**.

**Just looking?** Choose **Look around with sample data** on the sign-in screen, or **Try the sample workshop** in Profile. Everything there is made up and you can change it freely.

## For administrators: sign-in through the browser

A password works on every site, so this is optional. To let people sign in through the browser, which also covers company single sign-on, create one public OAuth client on your site. The app never creates it for you.

1. In the desk, search for **OAuth Client** and add one. Give it any name.
2. Set **Grant Type** to Authorization Code, **Response Type** to Code, and **Scopes** to `all openid`.
3. Put `in.lumevo.erp://oauth/callback` in both **Redirect URIs** and **Default Redirect URI**. Leave **Skip Authorization** off.
4. Save and copy the **Client ID**. The app uses PKCE and needs no secret. Never share the client secret.
5. Make a QR code of this address, with your own site and client ID, and let people scan it on the sign-in screen:

```
in.lumevo.erp://setup?site=https%3A%2F%2Ferp.example.org&client_id=YOUR_CLIENT_ID
```
