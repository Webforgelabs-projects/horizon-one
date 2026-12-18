package app.horizon.one

// A responsive document can keep its mobile breakpoints even with a desktop UA.
internal const val DESKTOP_VIEWPORT = """
(() => {
  if (window !== top || !/^https?:$/.test(location.protocol)) return;
  const selector = 'meta[name="viewport" i]';
  function widen(meta) {
    const width = Number((/\bwidth\s*=\s*(\d+)/i.exec(meta.content) || [])[1]);
    const content = 'width=' + (width > 1280 ? width : 1280);
    if (meta.content !== content) meta.content = content;
  }
  function install() {
    const head = document.head;
    if (!head) return false;
    if (head.__horizonDesktop) return true;
    const observer = new MutationObserver(records => {
      for (const record of records) {
        if (record.type === 'attributes' && record.target.matches(selector)) widen(record.target);
        for (const node of record.addedNodes)
          if (node.nodeType === 1 && node.matches(selector)) widen(node);
      }
    });
    observer.observe(head, {subtree:true, childList:true, attributeFilter:['name','content']});
    head.__horizonDesktop = true;
    const tags = head.querySelectorAll(selector);
    if (tags.length) tags.forEach(widen);
    else {
      const meta = document.createElement('meta');
      meta.name = 'viewport';
      widen(meta);
      head.appendChild(meta);
    }
    return true;
  }
  if (install()) return;
  const start = new MutationObserver(() => { if (install()) start.disconnect(); });
  start.observe(document, {childList:true, subtree:true});
  document.addEventListener('DOMContentLoaded', () => start.disconnect(), {once:true});
})();
"""
