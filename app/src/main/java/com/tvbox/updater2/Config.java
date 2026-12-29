package com.tvbox.updater2;

import android.content.Context;
import android.content.SharedPreferences;

final class Config {
    static final String ACTION_CHECK_NOW = "com.tvbox.updater2.CHECK_NOW";
    static final String ACTION_SET_CONFIG = "com.tvbox.updater2.SET_CONFIG";
    static final String OLD_UPDATER_PACKAGE = "com.tvbox.updater";

    private static final String CF_BASE = "https://gh.sszs.vip/";
    private static final String REPO = "youwhoop/tvbox-patch";
    static final String CF_MANIFEST = CF_BASE + "https://api.github.com/repos/" + REPO + "/contents/latest.json";
    static final String GH_MANIFEST = "https://api.github.com/repos/" + REPO + "/contents/latest.json";
    static final String CF_RAW_MANIFEST = CF_BASE + "https://raw.githubusercontent.com/" + REPO + "/main/latest.json";
    static final String GH_RAW_MANIFEST = "https://raw.githubusercontent.com/" + REPO + "/main/latest.json";

    // GitHub token is injected server-side by the CF proxy for our OTA repos.
    // Keep optional custom token override (via SET_CONFIG broadcast) for direct GitHub access.
    private static final String TOKEN_OBF = "";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("ota2_config", Context.MODE_PRIVATE);
    }

    static String token(Context ctx) {
        return prefs(ctx).getString("token", "");
    }

    static String cfBase(Context ctx) {
        String v = prefs(ctx).getString("cf_base", CF_BASE);
        return v.endsWith("/") ? v : v + "/";
    }

    static String manifestUrl(int index, Context ctx) {
        String gh = prefs(ctx).getString("github_manifest", GH_MANIFEST);
        String raw = prefs(ctx).getString("raw_manifest", GH_RAW_MANIFEST);
        String cf = cfBase(ctx);
        switch (index) {
            case 0: return cf + "https://api.github.com/repos/" + REPO + "/contents/latest.json";
            case 1: return cf + "https://raw.githubusercontent.com/" + REPO + "/main/latest.json";
            case 2: return gh;
            default: return raw;
        }
    }

    /** CF-first URL for a GitHub asset; falls back to direct GitHub URL. */
    static String cfAssetUrl(String original, Context ctx) {
        if (original.startsWith("https://") || original.startsWith("http://")) {
            return cfBase(ctx) + original;
        }
        return original;
    }

    static void saveConfig(Context ctx, String cfBase, String token, String githubManifest) {
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (cfBase != null && !cfBase.isEmpty()) ed.putString("cf_base", cfBase);
        if (token != null && !token.isEmpty()) ed.putString("token", token);
        if (githubManifest != null && !githubManifest.isEmpty()) ed.putString("github_manifest", githubManifest);
        ed.apply();
    }
}
