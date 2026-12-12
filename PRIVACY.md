# Privacy

Horizon One does not require a Webforgelabs account or server. The application does not include an advertising or analytics SDK. Android System WebView, Android and visited sites can make their own network requests. Search queries go to the selected provider.
Search suggestions are local by default. You can opt in separately for supported search providers. When enabled, eligible partial queries are sent directly to that provider while you type in ordinary tabs. Private tabs do not request suggestions or search your local history.


Ordinary tabs and metadata are held in app-local SQLite storage. Persistent sign-in cookies, IndexedDB and other web data are managed by the Android System WebView provider. Sites control the expiration of their cookies and tokens. The browser allows first-party cookies or blocks all cookies, according to the selected preference. WebView manages site rendering and its own security updates.

On providers that support the needed APIs, private browsing uses a distinct site-data profile. Private URLs and titles stay out of the ordinary database, bookmarks and backups. The app blocks screen capture and Android task previews while the private interface is visible. The provider may use disk while the session is open. WebView clears the private profile's site data after the last private tab closes, with cleanup of obsolete profile directories retried in a fresh process when necessary. An abrupt termination can defer cleanup. A new private session always uses a different profile name. Providers that cannot isolate and clear site data do not offer private browsing. You can end a session from the browser or from its Android notification when notifications are allowed. The notification contains no browsing details. Private browsing does not conceal activity from visited sites, network operators or search providers.

Downloads and explicitly shared items can persist outside the browser. Normal downloads store their transfer history locally. Backups are written through the Android document picker. WebView cookies, site storage, passwords, private tabs and engine caches are excluded. Android's app backup is disabled.
