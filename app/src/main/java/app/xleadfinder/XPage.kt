package app.xleadfinder

import org.json.JSONObject

/**
 * JavaScript the app runs inside the X page. It only reads the page, scrolls,
 * and puts the draft text into the reply box. Nothing here clicks Reply, Post,
 * Like, Follow or Message: you tap Reply yourself.
 */
object XPage {
    const val HOME = "https://x.com/home"
    const val LOGIN = "https://x.com/i/flow/login"

    fun searchUrl(query: String) =
        "https://x.com/search?q=${android.net.Uri.encode(query)}&src=typed_query&f=live"

    fun profileUrl(handle: String) = "https://x.com/${android.net.Uri.encode(handle)}"

    /** X's own reply composer with the draft already in it. */
    fun replyIntentUrl(postId: String, text: String) =
        "https://x.com/intent/post?in_reply_to=$postId&text=${android.net.Uri.encode(text)}"

    /** Same selectors as the Python script. Returns a JSON array of posts. */
    val READ_POSTS = """
        (function(){
          function num(el){
            if(!el) return '0';
            var l = el.getAttribute('aria-label') || '';
            var m = l.match(/^([\d.,]+[KkMm]?)/);
            return m ? m[1] : '0';
          }
          var out = [];
          document.querySelectorAll('article[data-testid="tweet"]').forEach(function(a){
            var t = a.querySelector('time');
            if(!t) return;                       // ads and promos have no timestamp
            var link = t.closest('a');
            if(!link) return;
            var tx = a.querySelector('[data-testid="tweetText"]');
            var nm = a.querySelector('[data-testid="User-Name"]');
            out.push({
              url: link.href,
              dt: t.getAttribute('datetime') || '',
              text: tx ? tx.innerText : '',
              name: nm ? nm.innerText.split('\n')[0] : '',
              replies: num(a.querySelector('[data-testid="reply"]')),
              reposts: num(a.querySelector('[data-testid="retweet"]')),
              likes: num(a.querySelector('[data-testid="like"]'))
            });
          });
          return JSON.stringify(out);
        })()
    """.trimIndent()

    fun withRepliesUrl(handle: String) = "https://x.com/${android.net.Uri.encode(handle)}/with_replies"
    const val SCREEN_NAME_SETTINGS = "https://x.com/settings/screen_name"

    /** Your own username, read from X's menu or its username settings page. */
    val MY_HANDLE = """
        (function(){
          var a = document.querySelector('a[data-testid="AppTabBar_Profile_Link"], a[data-testid="DashButton_ProfileIcon_Link"]');
          if (a) { var h = (a.getAttribute('href') || '').replace(/^\//, '').split('/')[0]; if (h) return h; }
          var s = document.querySelector('[data-testid="SideNav_AccountSwitcher_Button"]');
          if (s) { var m = (s.innerText || '').match(/@(\w{1,15})/); if (m) return m[1]; }
          var i = document.querySelector('input[name="typedScreenName"]');
          if (i && i.value) return i.value.replace(/^@/, '');
          return '';
        })()
    """.trimIndent()

    /** Status ids of every post on the page (your replies and the posts they answer). */
    val POST_IDS = """
        (function(){
          var ids = [];
          document.querySelectorAll('article[data-testid="tweet"] time').forEach(function(t){
            var a = t.closest('a'); if (!a) return;
            var m = (a.getAttribute('href') || '').match(/\/status\/(\d+)/);
            if (m) ids.push(m[1]);
          });
          return JSON.stringify(ids);
        })()
    """.trimIndent()

    /** On a post's page: is there already a post from you under it? */
    fun myReplyOnPost(postId: String, handle: String) = """
        (function(id, h){
          h = '@' + h.toLowerCase();
          var arts = document.querySelectorAll('article[data-testid="tweet"]');
          var mine = false;
          arts.forEach(function(a){
            var t = a.querySelector('time'); var link = t ? t.closest('a') : null;
            if (link && (link.getAttribute('href') || '').indexOf('/status/' + id) >= 0) return;  // the post itself
            var n = a.querySelector('[data-testid="User-Name"]');
            if (!n) return;
            n.querySelectorAll('a[href]').forEach(function(l){
              if ((l.getAttribute('href') || '').toLowerCase() === '/' + h.slice(1)) mine = true;
            });
            var words = (n.innerText || n.textContent || '').toLowerCase().split(/[\s·]+/);
            if (words.indexOf(h) >= 0) mine = true;
          });
          return JSON.stringify({count: arts.length, mine: mine});
        })(${JSONObject.quote(postId)}, ${JSONObject.quote(handle)})
    """.trimIndent()

    /** 'results' once posts are on the page, 'empty' when X says nothing matched. */
    val SEARCH_STATE = """
        (function(){
          if(document.querySelector('article[data-testid="tweet"]')) return 'results';
          if(document.querySelector('[data-testid="emptyState"]')) return 'empty';
          return 'loading';
        })()
    """.trimIndent()

    const val SCROLL = "window.scrollBy(0, 2500); 'ok'"

    val PROFILE = """
        (function(){
          var u = document.querySelector('[data-testid="UserName"]');
          var l = document.querySelector('[data-testid="UserLocation"]');
          return JSON.stringify({ready: !!u, loc: l ? l.innerText : ''});
        })()
    """.trimIndent()

    /** What the composer looks like right now. */
    val COMPOSER_STATE = """
        (function(){
          var b = document.querySelector('[data-testid="tweetTextarea_0"]');
          var toast = '';
          document.querySelectorAll('[data-testid="toast"]').forEach(function(x){ toast += x.innerText + ' '; });
          return JSON.stringify({url: location.href, box: !!b, text: b ? (b.innerText || '').trim() : '', toast: toast, sendStatus: window.__xlfSendStatus || 0});
        })()
    """.trimIndent()

    /**
     * Notes the result of X's own CreateTweet call when YOU tap Reply, so the
     * app knows the reply went out. It only listens; it never sends anything.
     */
    val WATCH_SEND = """
        (function(){
          if (window.__xlfWatching) return 'ok';
          window.__xlfWatching = true;
          window.__xlfSendStatus = 0;
          function isPost(u){ u = String(u || ''); return /\/(CreateTweet|CreateNoteTweet)(\?|$)/.test(u); }
          try {
            var of = window.fetch;
            if (of) {
              window.fetch = function(input, init){
                var u = (input && input.url) ? input.url : input;
                var p = of.apply(this, arguments);
                if (isPost(u)) p.then(function(r){ window.__xlfSendStatus = r.status; }, function(){});
                return p;
              };
            }
          } catch(e) {}
          try {
            var oo = XMLHttpRequest.prototype.open, os = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function(m, u){ this.__xlfPost = isPost(u); return oo.apply(this, arguments); };
            XMLHttpRequest.prototype.send = function(){
              var x = this;
              if (x.__xlfPost) x.addEventListener('loadend', function(){ window.__xlfSendStatus = x.status; });
              return os.apply(this, arguments);
            };
          } catch(e) {}
          return 'ok';
        })()
    """.trimIndent()

    /** Empties the reply box (select all, delete) and types the text in. Never presses Reply. */
    fun setBoxText(text: String) = """
        (function(){
          var b = document.querySelector('[data-testid="tweetTextarea_0"]');
          if(!b) return 'nobox';
          b.focus();
          document.execCommand('selectAll', false, null);
          document.execCommand('delete', false, null);
          document.execCommand('insertText', false, ${JSONObject.quote(text)});
          return 'ok';
        })()
    """.trimIndent()

    /** Empties the reply box so X doesn't keep the text as a saved draft. */
    val CLEAR_BOX = """
        (function(){
          var b = document.querySelector('[data-testid="tweetTextarea_0"]');
          if(!b || !(b.innerText || '').trim()) return 'empty';
          b.focus();
          document.execCommand('selectAll', false, null);
          document.execCommand('delete', false, null);
          return 'cleared';
        })()
    """.trimIndent()

    /** Puts text into the reply box. It types only; it never presses Reply. */
    fun insertText(text: String) = """
        (function(){
          var b = document.querySelector('[data-testid="tweetTextarea_0"]');
          if(!b) return 'nobox';
          b.focus();
          document.execCommand('insertText', false, ${JSONObject.quote(text)});
          return 'ok';
        })()
    """.trimIndent()

    /** 'yes' if a post on the page contains the snippet. Used to confirm your reply went out. */
    fun pageHasText(snippet: String) = """
        (function(s){
          function n(x){ return (x || '').replace(/\s+/g, ' ').trim().toLowerCase(); }
          s = n(s);
          var found = false;
          document.querySelectorAll('[data-testid="tweetText"]').forEach(function(e){
            if(n(e.innerText).indexOf(s) >= 0) found = true;
          });
          return found ? 'yes' : 'no';
        })(${JSONObject.quote(snippet)})
    """.trimIndent()

    val BODY_TEXT = "(function(){ return document.body ? document.body.innerText.slice(0, 4000) : ''; })()"

    /** Messages X shows when it refuses a sign-in. */
    val LOGIN_PROBLEMS = listOf(
        "could not log you in now",
        "couldn't log you in",
        "we were unable to log you in",
        "this browser is no longer supported",
        "something went wrong. try reloading",
        "we've temporarily limited",
        "temporarily locked",
    )
}
