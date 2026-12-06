package com.seekstars.muselauncher;

/**
 * 聊天背景图的页面侧配合脚本（纯 Java，可单元测试）。
 * WebView 本身设为透明后，还需要页面根元素背景透明，容器下方的背景图才能透出来；
 * 页面自带的卡片/气泡仍有各自底色，配合原生侧的主题色半透明遮罩保证文字可读性。
 */
public final class BackgroundHelper {

    /** 注入的样式元素 id，移除时按此定位 */
    public static final String STYLE_ELEMENT_ID = "muse-launcher-bg-style";

    /** 遮罩不透明度：背景图之上、WebView 之下压一层主题底色，图片只淡淡透出 */
    public static final int SCRIM_ALPHA = 204;

    private BackgroundHelper() {
    }

    /** 在页面里装上透明背景样式（重复执行幂等）。 */
    public static String buildApplyScript() {
        return "(function(){try{"
                + "var id='" + STYLE_ELEMENT_ID + "';"
                + "var el=document.getElementById(id);"
                + "if(!el){el=document.createElement('style');el.id=id;"
                + "(document.head||document.documentElement).appendChild(el);}"
                + "el.textContent='html,body{background:transparent !important;}';"
                + "}catch(e){}})();";
    }

    /** 恢复默认：摘掉透明背景样式，页面回到自带底色。 */
    public static String buildRemoveScript() {
        return "(function(){try{"
                + "var el=document.getElementById('" + STYLE_ELEMENT_ID + "');"
                + "if(el&&el.parentNode)el.parentNode.removeChild(el);"
                + "}catch(e){}})();";
    }
}
