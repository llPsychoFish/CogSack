# Phase 3 Research: Search Providers & HTML-to-Markdown Cleaning (2026-12-09)

## Search Providers (2026, verified against vendor docs)

### Tavily (recommended default keyed provider)
- **Free tier**: 1,000 credits/month, no credit card required. Credits reset on calendar 1st.
- **Pricing**: Basic search = 1 credit/req (~$0.008 pay-as-you-go), Advanced = 2 credits/req.
- **Keyless eval**: `X-Tavily-Access-Mode: keyless` header unlocks `/search` and `/extract` without signup; unpublished rate limits; good for testing before user configures a key.
- **Registered free tier**: 100 RPM shared per account/org.
- **Endpoints**: Search, Extract, Crawl, Map, Research. Search returns `results[]` with `title`, `url`, `content`.
- **Notes**: Acquired by Nebius (Feb 2026). "Zero data retention" per FAQ (unverified scope).

### Exa (alternative keyed)
- **Free tier**: $10/month recurring + $10 one-time onboarding bonus (first team only, resets calendar 1st). No card for Starter.
- **Pricing**: Lite search $4/1K, Auto $7/1K, Deep $12/1K. Contents $1/1K pages.
- **Rate**: 10 QPS free search. No keyless access — signup required before first call.

### Brave Search (no longer free)
- **Free tier**: Removed Feb 2026. Now $5/month credit (~1,000 searches at $5/1K), then $5/1K.
- **Card required** to activate plan. No keyless access.
- **Terms**: Prohibits using results to train AI models; storage restrictions.

### Serper (one-time free)
- **Free tier**: 2,500 queries once on signup, valid 6 months. Then ~$1/1K.
- **Results**: Google SERP (organic[], news[], answerBox).

### DuckDuckGo HTML (keyless fallback — unreliable)
- **Instant Answer API**: Official but returns empty documents (not a web index).
- **HTML/lite scraping**: Unofficial; bot challenges (HTTP 202, captcha "Select all squares containing a duck") on datacenter IPs; rate-limited with no SLA; `ddgs` library throttled.
- **Verdict**: Best-effort fallback only. Show degradation chip when it fails. Do not rely on for production search.

### Recommendation
- **Primary keyed**: Tavily (1,000 free credits/month, no card, good API).
- **Keyless fallback**: DuckDuckGo HTML scraping with bot-challenge detection → empty list + degradation chip.
- **Future options**: Exa, Brave (if user pays), Serper.

## HTML-to-Markdown Cleaning (Jsoup + flexmark-java)

### Pipeline
1. **Fetch**: OkHttp GET with 10s timeout, user-agent "CogSackFetcher/1.0", 2MB response cap, follow redirects.
2. **Parse/Clean**: jsoup parse (`Jsoup.parse(html)` or `Jsoup.parseBodyFragment` for fragments), remove `script, style, noscript, nav, footer, header, .cookie-banner, .ad, iframe, form`.
3. **Select content**: `article` → `main` → `body` fallback.
4. **Convert**: `com.vladsch.flexmark:flexmark-html2md-converter:0.64.8` `FlexmarkHtmlConverter` → markdown.
5. **Truncate**: ~2000 chars (~500 tokens) for context injection.

### Key facts
- jsoup is NOT an HTML-to-Markdown converter; it only parses/repairs/cleans HTML.
- flexmark-java handles headings, lists, links, emphasis, images, fenced code, tables (GFM).
- jsoup does not execute JavaScript; accept server-rendered content gaps.
- Versions verified: jsoup 1.21.1, flexmark-html2md-converter 0.64.8.

## API Key Storage (Android Keystore)

### Approach
- `androidx.security:security-crypto` `EncryptedSharedPreferences` with `MasterKey` (AES256-GCM, Android Keystore-backed).
- Store key per provider name: "tavily", "exa", "brave", "serper".
- Never store keys in plaintext SharedPreferences, source code, or logs.
- Key survives process death; cleared on app uninstall.

### Version
- `androidx-security-crypto:1.1.0-alpha06` (verified available).

## Phase 3 Device Verification (pending — no device attached)
- Tavily search returns results on Infinix X6728B (mobile network)
- DuckDuckGo fallback behavior on mobile IP (may work better than datacenter)
- Citation answer quality on 1–4B model
- Encrypted key survives process death (`am kill`)
- Settings screen API key save/test/remove
