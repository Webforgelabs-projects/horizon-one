# Privacy

Horizon One does not require a Webforgelabs account or server. The application does not include an advertising or analytics SDK. Android System WebView, Android and visited sites can make their own network requests. Search queries go to the selected provider.
Search suggestions are local by default. You can opt in separately for supported search providers. When enabled, eligible partial queries are sent directly to that provider while you type in ordinary tabs. Private tabs do not request suggestions or search your local history.


Ordinary tabs and metadata are held in app-local SQLite storage. Persistent sign-in cookies, IndexedDB and other web data are managed by the Android System WebView provider. Sites control the expiration of their cookies and tokens. The browser allows first-party cookies or blocks all cookies, according to the selected preference. WebView manages site rendering and its own security updates.

On providers that support the needed APIs, private browsing uses a distinct site-data profile. Private URLs and titles stay out of the ordinary database, bookmarks and backups. The app blocks screen capture and Android task previews while the private interface is visible. The provider may use disk while the session is open. WebView clears the private profile's site data after the last private tab closes, with cleanup of obsolete profile directories retried in a fresh process when necessary. An abrupt termination can defer cleanup. A new private session always uses a different profile name. Providers that cannot isolate and clear site data do not offer private browsing. You can end a session from the browser or from its Android notification when notifications are allowed. The notification contains no browsing details. Private browsing does not conceal activity from visited sites, network operators or search providers.

Downloads and explicitly shared items can persist outside the browser. Normal downloads store their transfer history locally. Backups are written through the Android document picker. WebView cookies, site storage, passwords, private tabs and engine caches are excluded. Android's app backup is disabled.

## Content blocking

Ad blocking is on by default. The browser checks HTTP and HTTPS subresource URLs locally against supported EasyList and AdGuard Mobile Ads rules using Brave’s adblock-rust. EasyPrivacy and third-party HaGeZi Light tracking protection is optional. The main document is never blocked. The browser compares the top-level site and the resource host using the engine’s embedded domain resolver. Resource types are inferred from available request headers and path extensions. WebView may not expose redirected or service worker requests. Some ads, including video ads, may still appear.

Manual filter updates contact easylist.to, filters.adtidy.org, raw.githubusercontent.com and secure.fanboy.co.nz over HTTPS without sending the pages you visit. If an update fails validation, the previous index stays in use. Rules are shared across tabs. The index does not store request URLs.

Built-in code checks supported ad containers and optional EasyList Cookie notices on the page, including elements added later. The browser restricts ad selectors to a subset of CSS and accepts only simple notice classes and IDs. The browser does not run scripts from filter lists. Hiding notices does not accept or reject cookies. Modal prompts and unrecognized banners may remain visible.

Pull to refresh checks the gesture target locally on release to avoid reloading over nested scrolling areas and interactive controls. Turn it off in Settings if it interferes with a site.

A pause applies to the current live page until you leave the host or the page is unloaded. Persistent exceptions are exact hostnames stored on this device. Private pages cannot add them. Exceptions are excluded from exported backups.

## Sleeping pages

Automatic mode schedules eligible inactive pages for unloading after five minutes. Horizon One checks for media and form edits before scheduled sleep. These checks cannot detect every web app state. In-memory navigation snapshots for up to eight ordinary tabs are limited to 256 KiB each. Android may reclaim pages sooner. Save work before leaving a page.

## Media, downloads and offline pages

The video chooser reads bounded lists of media elements and links on demand. Each tab also keeps a short in-memory list of candidate media requests until navigation. Choosing an item and confirming starts an HTTPS download. Horizon One can use first-party cookies for the original same-origin request. It does not forward the Cookie header on redirects. URLs in ordinary download records can contain access tokens. Remove the record when it is no longer needed. A partial regular transfer and its validator remain in app storage until completion, cancellation, restart from zero or record removal. Private transfers do not keep a resumable history. Their temporary files are removed on completion or failure, with cleanup after an interrupted session on the next launch.


Saving a page offline can retain sensitive information visible at the time of capture. Archives and their index remain in private app storage until deleted. They are separate from history, bookmarks, site data and portable backups. The reader disables JavaScript, file access and network loading. Opening the original starts a regular online visit.

## Local activity

The protection screen counts blocked network requests in regular tabs. Its counters contain no URLs or site identifiers. Recent increments can be lost if the process is killed before a batch is written. Statistics can be reset independently. Inactive tab handling keeps local timestamps and protection flags keyed by ordinary tab ID. Neither activity dataset is exported in portable backups.

Site-specific clearing uses the installed provider's site boundaries, which can include related subdomains. The action is unavailable when the WebView provider lacks selective deletion. It does not remove saved pages, history, downloads or permissions held outside that storage.
