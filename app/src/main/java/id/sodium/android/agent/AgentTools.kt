package id.sodium.android.agent

import id.sodium.android.webview.UrlUtils

/**
 * Agent tool definitions — the Android port of desktop
 * `agent_tools_schema()` + `structured_scraper_js()` + the JS in
 * `execute_tool` (`agent.rs`), and `PLAN-AI-AGENT.md` §5–6.
 *
 * Mapping (see `docs/agent-android.md` for the full table):
 * - get_current_url, scrape_text, scrape_structured, navigate,
 *   wait_for_element, click, type_text, capture_screenshot,
 *   print_page, request_confirm, write_file, read_csv,
 *   remember, forget_memory → implemented.
 * - list_skills / read_skill → NOT implemented (no on-device skill
 *   store on Android; memory is the store instead).
 * - read_sheet → NOT implemented (needs Google Sheets auth).
 *
 * Safety, enforced here and in the engine (never in the LLM):
 * - `navigate` uses exact-or-dot-suffix domain matching via
 *   [UrlUtils] — the desktop suffix hole (`evilshopee.co.id`
 *   passing for `shopee.co.id`, pre-release checklist) is closed.
 * - `click` / `type_text` / `write_file` / `print_page` always
 *   require user confirmation first (engine gate).
 * - `write_file` never silently overwrites: an existing file needs
 *   an explicit overwrite confirmation describing the clash.
 * - File names are validated like desktop's `valid_skill_name`:
 *   letters/digits/`._-` only, no `/`, no `..`, max 100 chars.
 *
 * Pure Kotlin — unit-testable on the JVM.
 */
object AgentTools {

    val TOOL_NAMES = listOf(
        "get_current_url", "scrape_text", "scrape_structured", "navigate",
        "wait_for_element", "click", "type_text", "capture_screenshot",
        "print_page", "request_confirm", "write_file", "read_csv",
        "remember", "forget_memory",
    )

    /** Tools that mutate state and therefore ALWAYS need confirmation. */
    val CONFIRM_TOOLS = setOf(
        "click", "type_text", "write_file", "print_page", "capture_screenshot",
        "remember", "forget_memory", "request_confirm",
    )

    /** Validate tool arguments before any execution. Returns an error string, or null when OK. */
    fun validateArgs(name: String, args: Map<String, Any?>): String? {
        if (name !in TOOL_NAMES) return "Tool '$name' tidak dikenal"
        fun need(key: String): String? {
            val v = args[key] as? String
            return if (v.isNullOrBlank()) "Argumen '$key' wajib diisi untuk tool '$name'" else null
        }
        return when (name) {
            "get_current_url", "scrape_text", "scrape_structured",
            "navigate", "wait_for_element", "click", "type_text",
            "capture_screenshot", "print_page" -> need("service_id")
            "write_file" -> need("filename") ?: need("content") ?: validateFileName(args["filename"] as String)
            "read_csv" -> need("filename") ?: validateFileName(args["filename"] as String)
            "remember" -> need("text")
            // forget_memory: id OR text (the LLM never sees internal ids).
            "forget_memory" -> {
                val id = args["id"] as? String
                val text = args["text"] as? String
                if (id.isNullOrBlank() && text.isNullOrBlank()) {
                    "Argumen 'id' atau 'text' wajib diisi untuk tool 'forget_memory'"
                } else {
                    null
                }
            }
            else -> null
        }
    }

    /** Desktop `valid_skill_name`: no separators, no traversal, max 100 chars. */
    fun validateFileName(name: String): String? {
        if (name.isBlank() || name.length > 100) return "Nama file tidak valid"
        if (name.contains('/') || name.contains('\\') || name.contains("..")) {
            return "Nama file tidak boleh mengandung '/' atau '..'"
        }
        if (!name.all { it.isLetterOrDigit() || it in "._-" }) {
            return "Nama file hanya boleh huruf, angka, '.', '_' dan '-'"
        }
        return null
    }

    /** Desktop `classify_platform` (label only — never a security check). */
    fun classifyPlatform(url: String): String {
        val lower = url.lowercase()
        return when {
            "shopee.co.id" in lower -> "Shopee"
            "tokopedia.com" in lower -> "Tokopedia"
            "whatsapp.com" in lower -> "WhatsApp"
            "telegram.org" in lower -> "Telegram"
            else -> "Web"
        }
    }

    /** Navigate is allowed only inside the service's own domain (exact or dot-suffix). */
    fun isNavigateAllowed(serviceUrl: String, targetUrl: String): Boolean =
        !UrlUtils.isExternalUrl(serviceUrl, targetUrl)

    // --- JS snippets (ported from agent.rs execute_tool / PLAN §6) ---

    fun getCurrentUrlJs(): String =
        "JSON.stringify({url:location.href,title:document.title});"

    fun scrapeTextJs(selector: String): String {
        val sel = Json.stringify(selector)
        return "const sel=$sel;" +
            "const root=sel?document.querySelector(sel):document.body;" +
            "if(!root) return JSON.stringify({error:'Selector tidak ditemukan'});" +
            "const skip=new Set(['SCRIPT','STYLE','NOSCRIPT','SVG','PATH']);" +
            "const lines=[];const seen=new Set();" +
            "const walk=(el)=>{" +
            "if(!el||skip.has(el.tagName))return;" +
            "const st=window.getComputedStyle(el);" +
            "if(st.display==='none'||st.visibility==='hidden')return;" +
            "let own='';" +
            "for(const n of el.childNodes){if(n.nodeType===3)own+=n.textContent;}" +
            "own=own.replace(/\\s+/g,' ').trim();" +
            "const aria=(el.getAttribute&&el.getAttribute('aria-label')||'').replace(/\\s+/g,' ').trim();" +
            "const t=aria||own;" +
            "if(t&&!seen.has(t)){seen.add(t);lines.push(t);}" +
            "for(const c of el.children)walk(c);};" +
            "walk(root);" +
            "const joined=lines.join('\\n').slice(0,9000);" +
            "return JSON.stringify({url:location.href,title:document.title,text:joined});"
    }

    fun clickJs(selector: String): String {
        val sel = Json.stringify(selector)
        return "const el=document.querySelector($sel);" +
            "if(!el) return 'ERROR: Elemen tidak ditemukan';" +
            "el.click(); return 'clicked';"
    }

    /** Click by visible text (fallback when a selector fails). */
    fun clickByTextJs(text: String): String {
        val needle = Json.stringify(text)
        return "const needle=$needle.toLowerCase();" +
            "const els=[...document.querySelectorAll('button,a,[role=button],input[type=submit]')];" +
            "const el=els.find(e=>(e.innerText||e.value||'').toLowerCase().includes(needle));" +
            "if(!el) return 'ERROR: Elemen dengan teks tersebut tidak ditemukan';" +
            "el.click(); return 'clicked';"
    }

    fun typeTextJs(selector: String, text: String): String {
        val sel = Json.stringify(selector)
        val txt = Json.stringify(text)
        return "const el=document.querySelector($sel);" +
            "if(!el) return 'ERROR: Input tidak ditemukan';" +
            "el.focus();" +
            "const proto=el.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;" +
            "const setter=Object.getOwnPropertyDescriptor(proto,'value')?.set;" +
            "if(setter) setter.call(el,$txt); else el.value=$txt;" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "return 'typed';"
    }

    /** Wait up to 10s for a selector; returns 'found' or 'timeout'. */
    fun waitForElementJs(selector: String): String {
        val sel = Json.stringify(selector)
        return "(async()=>{const sel=$sel;const end=Date.now()+10000;" +
            "while(Date.now()<end){if(document.querySelector(sel))return 'found';" +
            "await new Promise(r=>setTimeout(r,300));}return 'timeout';})();"
    }

    /** Structured scrapers, ported verbatim in behaviour from agent.rs. */
    fun structuredScraperJs(scraper: String): String = when (scraper) {
        "shopee_orders" -> """
            const items=[];
            let cards=document.querySelectorAll('[class*="order-item"],[class*="order-card"],.order-list-item');
            if(!cards.length) cards=document.querySelectorAll('[data-testid*="order"]');
            cards.forEach((c,idx)=>{if(idx>=30)return;
              const q=(s)=>c.querySelector(s)?.textContent?.trim()||'';
              items.push({orderId:q('[class*="order-id"],[class*="order-sn"],[data-testid*="order-id"]'),
                buyer:q('[class*="buyer"],[class*="username"],[data-testid*="buyer"]'),
                status:q('[class*="status"],[data-testid*="status"]'),
                total:q('[class*="total"],[class*="price"],[data-testid*="total"]'),
                product:q('[class*="product-name"],[class*="item-name"]'),
                text:(c.innerText||'').trim().slice(0,260)});});
            if(!items.length){document.querySelectorAll('[role="row"],[role="listitem"]').forEach((r,idx)=>{
              if(idx>=25)return;const t=(r.innerText||'').trim();
              if(t)items.push({text:t.slice(0,260)});});}
            return JSON.stringify({url:location.href,scraper:'shopee_orders',count:items.length,orders:items}).slice(0,12000);
        """.trimIndent()
        "shopee_chat" -> """
            const chats=[];
            let rows=document.querySelectorAll('[class*="conversation-item"],[class*="chat-item"],[class*="session-item"]');
            if(!rows.length) rows=document.querySelectorAll('[data-testid*="chat"],[data-testid*="conversation"]');
            if(!rows.length) rows=document.querySelectorAll('[role="listitem"],[role="row"]');
            rows.forEach((r,idx)=>{if(idx>=30)return;
              const q=(s)=>r.querySelector(s)?.textContent?.trim()||'';
              const t=(r.innerText||'').trim();if(!t)return;
              chats.push({buyer:q('[class*="name"],[class*="user"],[class*="title"]'),
                preview:q('[class*="message"],[class*="preview"],[class*="content"]'),
                unread:q('[class*="unread"],[class*="badge"]'),text:t.slice(0,220)});});
            return JSON.stringify({url:location.href,scraper:'shopee_chat',count:chats.length,chats}).slice(0,12000);
        """.trimIndent()
        "shopee_products" -> """
            const products=[];
            let rows=document.querySelectorAll('[class*="product-item"],[class*="product-list-item"],.product-row,tr');
            if(!rows.length) rows=document.querySelectorAll('[role="row"],[role="listitem"]');
            rows.forEach((r,idx)=>{if(idx>=35)return;
              const q=(s)=>r.querySelector(s)?.textContent?.trim()||'';
              const t=(r.innerText||'').trim();if(!t)return;
              products.push({name:q('[class*="product-name"],[class*="name"]'),
                sku:q('[class*="sku"]'),price:q('[class*="price"]'),
                stock:q('[class*="stock"]'),text:t.slice(0,240)});});
            return JSON.stringify({url:location.href,scraper:'shopee_products',count:products.length,products}).slice(0,12000);
        """.trimIndent()
        "tokopedia_orders" -> """
            const items=[];
            let cards=document.querySelectorAll('[data-testid*="orderCard"],[data-testid*="order-card"],[data-testid*="order"]');
            if(!cards.length) cards=document.querySelectorAll('[class*="order-card"],[class*="orderItem"]');
            cards.forEach((c,idx)=>{if(idx>=30)return;
              const q=(s)=>c.querySelector(s)?.textContent?.trim()||'';
              items.push({orderId:q('[data-testid*="order-id"],[data-testid*="invoice"],[class*="invoice"]'),
                buyer:q('[data-testid*="buyer"],[class*="buyer"]'),
                status:q('[data-testid*="status"],[class*="status"]'),
                total:q('[data-testid*="total"],[class*="total"],[class*="price"]'),
                text:(c.innerText||'').trim().slice(0,260)});});
            if(!items.length){document.querySelectorAll('[role="row"],[role="listitem"]').forEach((r,idx)=>{
              if(idx>=25)return;const t=(r.innerText||'').trim();
              if(t)items.push({text:t.slice(0,260)});});}
            return JSON.stringify({url:location.href,scraper:'tokopedia_orders',count:items.length,orders:items}).slice(0,12000);
        """.trimIndent()
        "tokopedia_chat" -> """
            const chats=[];
            let rows=document.querySelectorAll('[data-testid*="chatItem"],[data-testid*="chat-item"],[data-testid*="conversation"]');
            if(!rows.length) rows=document.querySelectorAll('[class*="chat-item"],[class*="chatItem"]');
            if(!rows.length) rows=document.querySelectorAll('[role="listitem"],[role="row"]');
            rows.forEach((r,idx)=>{if(idx>=30)return;
              const t=(r.innerText||'').trim();if(!t)return;
              chats.push({text:t.slice(0,220)});});
            return JSON.stringify({url:location.href,scraper:'tokopedia_chat',count:chats.length,chats}).slice(0,12000);
        """.trimIndent()
        "tokopedia_products" -> """
            const products=[];
            let rows=document.querySelectorAll('[data-testid*="product"],[class*="product-card"],tr');
            if(!rows.length) rows=document.querySelectorAll('[role="row"],[role="listitem"]');
            rows.forEach((r,idx)=>{if(idx>=35)return;
              const q=(s)=>r.querySelector(s)?.textContent?.trim()||'';
              const t=(r.innerText||'').trim();if(!t)return;
              products.push({name:q('[data-testid*="productName"],[class*="name"]'),
                sku:q('[data-testid*="sku"],[class*="sku"]'),
                price:q('[data-testid*="price"],[class*="price"]'),
                stock:q('[data-testid*="stock"],[class*="stock"]'),text:t.slice(0,240)});});
            return JSON.stringify({url:location.href,scraper:'tokopedia_products',count:products.length,products}).slice(0,12000);
        """.trimIndent()
        else -> """
            const lines=[];
            document.querySelectorAll('h1,h2,h3,a,button,[role="row"],[role="listitem"]').forEach((el,idx)=>{
              if(idx>=80)return;
              const t=(el.getAttribute('aria-label')||el.innerText||'').trim();
              if(t)lines.push({tag:el.tagName.toLowerCase(),text:t.slice(0,200)});});
            return JSON.stringify({url:location.href,scraper:'generic',items:lines}).slice(0,12000);
        """.trimIndent()
    }

    /** OpenAI function-calling schema for the tools above (desktop parity). */
    fun toolsSchemaJson(): String = Json.stringify(
        listOf(
            tool("get_current_url", "Ambil URL dan judul halaman yang sedang terbuka di webview layanan.", mapOf("service_id" to "ID layanan Sodium")),
            tool("scrape_text", "Ambil teks yang terlihat di halaman webview layanan (DOM scraper).", mapOf("service_id" to "ID layanan Sodium", "selector" to "CSS selector opsional; kosong = seluruh body")),
            tool("scrape_structured", "Jalankan scraper terstruktur khusus Shopee Seller atau Tokopedia Seller.", mapOf("service_id" to "ID layanan Sodium", "scraper" to "Nama scraper: shopee_orders | shopee_chat | shopee_products | tokopedia_orders | tokopedia_chat | tokopedia_products | generic")),
            tool("navigate", "Arahkan webview layanan ke URL tertentu (harus satu domain dengan layanan).", mapOf("service_id" to "ID layanan Sodium", "url" to "URL tujuan")),
            tool("wait_for_element", "Tunggu CSS selector muncul di halaman (maks 10 detik).", mapOf("service_id" to "ID layanan Sodium", "selector" to "CSS selector")),
            tool("click", "Klik elemen berdasarkan CSS selector (meminta konfirmasi user terlebih dahulu).", mapOf("service_id" to "ID layanan Sodium", "selector" to "CSS selector", "description" to "Penjelasan singkat apa yang diklik")),
            tool("type_text", "Isi teks ke elemen input/textarea (meminta konfirmasi user terlebih dahulu).", mapOf("service_id" to "ID layanan Sodium", "selector" to "CSS selector", "text" to "Teks yang diisi", "description" to "Penjelasan singkat teks apa yang diisi")),
            tool("capture_screenshot", "Ambil screenshot halaman webview layanan sebagai PNG dan simpan di app. Pengiriman ke Telegram opsional (default false, butuh konfirmasi user).", mapOf("service_id" to "ID layanan Sodium", "caption" to "Keterangan gambar opsional", "send_to_telegram" to "Kirim gambar ke Telegram (true/false)")),
            tool("print_page", "Buka dialog cetak (print) untuk halaman layanan yang sedang aktif (meminta konfirmasi user).", mapOf("service_id" to "ID layanan Sodium", "description" to "Apa yang ingin dicetak")),
            tool("request_confirm", "Minta konfirmasi pengguna sebelum melanjutkan aksi penting.", mapOf("action_description" to "Deskripsi aksi dalam bahasa Indonesia yang jelas", "details" to "Detail tambahan")),
            tool("write_file", "Buat file laporan/CSV/teks di folder agent app. Pengiriman ke Telegram opsional (default false, butuh konfirmasi user). File yang sudah ada TIDAK ditimpa diam-diam.", mapOf("filename" to "Nama file (mis. pesanan_hari_ini.csv)", "content" to "Isi file teks/CSV/JSON/MD", "send_to_telegram" to "Kirim file ke Telegram juga (true/false)")),
            tool("read_csv", "Baca file CSV di folder agent app (dibuat oleh write_file) dan ringkas isinya. Delimiter koma/semicolon didukung.", mapOf("filename" to "Nama file CSV di folder agent")),
            tool("remember", "Simpan sebuah fakta agar agent ingat di percakapan berikutnya (meminta konfirmasi user).", mapOf("text" to "Fakta yang disimpan")),
            tool("forget_memory", "Lupakan sebuah fakta yang tersimpan (meminta konfirmasi user).", mapOf("id" to "ID fakta dari daftar memori (opsional bila teks diisi)", "text" to "Atau teks fakta yang dilupakan")),
        ),
    )

    private fun tool(name: String, description: String, params: Map<String, String>): Map<String, Any?> {
        val properties = LinkedHashMap<String, Any?>()
        val required = ArrayList<String>()
        for ((key, desc) in params) {
            // send_to_telegram is a real boolean; the engine also
            // coerces the string "true"/"false" if a model sends that.
            val type = if (key == "send_to_telegram") "boolean" else "string"
            properties[key] = mapOf("type" to type, "description" to desc)
            // selector / caption / details / send_to_telegram / id (forget_memory) are optional.
            if (key !in setOf("selector", "caption", "details", "send_to_telegram", "id")) required.add(key)
        }
        return mapOf(
            "type" to "function",
            "function" to mapOf(
                "name" to name,
                "description" to description,
                "parameters" to mapOf(
                    "type" to "object",
                    "properties" to properties,
                    "required" to required,
                ),
            ),
        )
    }
}
