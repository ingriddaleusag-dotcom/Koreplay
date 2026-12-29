package com.github.catvod.crawler;

import androidx.annotation.Keep;

/**
 * 网盘账号中心 ENV 桥：core 里的 JS/Python 爬虫通过它读取用户在
 * 设置 → 网盘账号 登录的网盘凭证（键名与 drpy-node 一致）。
 * 实现由 app 层在启动时注册；未注册时读取返回空、写入丢弃。
 * 授权按订阅判定，未授权读取返回空并触发宿主弹窗。
 */
@Keep
public final class PanEnvBridge {

    public interface Provider {
        String get(String envKey);

        void set(String envKey, String value);
    }

    private static volatile Provider provider;

    private PanEnvBridge() {
    }

    public static void register(Provider p) {
        provider = p;
    }

    @Keep
    public static String get(String envKey) {
        Provider p = provider;
        if (p == null || envKey == null) return "";
        try {
            String value = p.get(envKey);
            return value == null ? "" : value;
        } catch (Exception ignored) {
            return "";
        }
    }

    @Keep
    public static void set(String envKey, String value) {
        Provider p = provider;
        if (p == null || envKey == null) return;
        try {
            p.set(envKey, value == null ? "" : value);
        } catch (Exception ignored) {
        }
    }
}
