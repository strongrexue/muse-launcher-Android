package com.seekstars.muselauncher;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 背景图页面配合脚本：样式注入/移除的契约 */
public class BackgroundHelperTest {

    @Test
    public void applyScript_installsTransparentStyleWithStableId() {
        String js = BackgroundHelper.buildApplyScript();
        assertTrue(js.contains(BackgroundHelper.STYLE_ELEMENT_ID));
        assertTrue(js.contains("createElement('style')"));
        assertTrue(js.contains("html,body{background:transparent !important;}"));
    }

    @Test
    public void removeScript_removesSameElement() {
        String js = BackgroundHelper.buildRemoveScript();
        assertTrue(js.contains(BackgroundHelper.STYLE_ELEMENT_ID));
        assertTrue(js.contains("removeChild"));
        assertFalse(js.contains("createElement"));
    }

    @Test
    public void scrimAlpha_keepsTextReadable() {
        // 遮罩必须足够不透明（>50%），否则背景图会干扰聊天文字
        assertTrue(BackgroundHelper.SCRIM_ALPHA > 127);
        assertTrue(BackgroundHelper.SCRIM_ALPHA <= 255);
    }
}
