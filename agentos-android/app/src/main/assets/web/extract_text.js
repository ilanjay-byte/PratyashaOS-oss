// AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the open page's readable text for "read this page"
// (and later "summarize this page"). Runs through WebView.evaluateJavascript and returns a
// plain string; nothing on the page can call back into AgentOS. Prefers <article>/<main>, else
// the element holding the most paragraph text; skips navigation, menus, footers and forms.
(function () {
  var SKIP = 'nav,header,footer,aside,form,script,style,noscript,button,select,svg,[role=navigation],[role=banner],[role=contentinfo],[aria-hidden=true]';
  function visible(el) {
    var s = window.getComputedStyle(el);
    return s.display !== 'none' && s.visibility !== 'hidden';
  }
  function blocks(root) {
    var out = [];
    var nodes = root.querySelectorAll('h1,h2,h3,p,li,blockquote,pre');
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (n.closest(SKIP) || !visible(n)) continue;
      if (n.tagName === 'LI' && n.closest('p')) continue;
      var t = (n.innerText || '').replace(/\s+/g, ' ').trim();
      if (t.length < 2) continue;
      if (n.tagName === 'LI' && t.length < 25) continue;
      out.push(t);
    }
    return out;
  }
  var root = document.querySelector('article') || document.querySelector('main') || document.querySelector('[role=main]');
  if (!root) {
    var best = document.body, bestLen = 0;
    var ps = document.querySelectorAll('p');
    for (var i = 0; i < ps.length; i++) {
      var parent = ps[i].parentElement;
      if (!parent) continue;
      var len = 0, kids = parent.querySelectorAll(':scope > p');
      for (var k = 0; k < kids.length; k++) len += (kids[k].innerText || '').length;
      if (len > bestLen) { bestLen = len; best = parent; }
    }
    root = bestLen > 200 ? best : document.body;
  }
  var parts = blocks(root);
  if (parts.length === 0) parts = [(document.body.innerText || '').replace(/\s+/g, ' ').trim()];
  var text = parts.join('\n');
  if (text.length > 20000) text = text.substring(0, 20000);
  return JSON.stringify({ title: document.title || '', text: text });
})();
