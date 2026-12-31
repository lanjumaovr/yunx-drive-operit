// SPDX-License-Identifier: AGPL-3.0-only
// 2026-12-31: read the account label without exporting the WebView's credentials.
package app.operit.yunx.login;


final class Account {
    // Only providers with an upstream identity endpoint are eligible for automatic login.
    static boolean supported(String source) { return !Identity.origin(source).isEmpty(); }
    // Reject control/bidi formatting and placeholders rather than guessing a user's identity.
    static String clean(String s){
        if (s==null || s.length()>160) return "";
        String name=s.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "").trim();
        if (name.isEmpty() || name.length()>80 || name.matches("(?i)null|undefined|guest|login|登录|未登录|立即登录|游客")) return "";
        return name;
    }
}
