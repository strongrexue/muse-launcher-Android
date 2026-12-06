package com.seekstars.muselauncher;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * CharmHarvestHelper 的接线断言：采集脚本只能真机/冒烟验，这里锁住关键
 * 片段（桥名与方法、原生卡定位、blob 候选收集、只读观察口径）不被误删。
 */
public class CharmHarvestHelperTest {

    @Test
    public void startScript_installsAndStarts() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("window.__museCharmHarvest"));
        assertTrue(s.contains("version: VERSION"));
        assertTrue(s.contains("__museCharmHarvest.start()"));
        assertTrue(CharmHarvestHelper.buildStopScript().contains("__museCharmHarvest.stop()"));
    }

    @Test
    public void script_reportsThroughCharmBridge() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("window.MuseCharm"));
        // 统一经 sendBridge 分发到 MuseCharm 的各方法（harvest/blob 共用）
        assertTrue(s.contains("window.MuseCharm[method]"));
        assertTrue(s.contains("sendBridge('onHarvest'"));
        assertTrue(s.contains("__museCharm = true"));
        assertTrue(s.contains("kind = 'harvest'"));
        assertTrue(s.contains("nativeCard: true"));
    }

    @Test
    public void script_findsNativeCardAndCharmMedia() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("status-avatar"));
        assertTrue(s.contains("hatch-muse-charm-media"));
        assertTrue(s.contains("currentSrc"));
        assertTrue(s.contains("poster"));
        // 状态词表与宿主挑选口径同源（空闲/努力工作）；长词在前保证整词命中
        assertTrue(s.contains("努力工作中|空闲中|努力工作|工作中"));
    }

    @Test
    public void script_collectsResourceCandidatesWhenVideoNotHttp() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("getEntriesByType('resource')"));
        assertTrue(s.contains("mp4|webm"));
        // videoSrc 不是 http(s)（blob/空/相对地址）才收集候选
        assertTrue(s.contains("!/^https?:\\/\\//i.test(videoSrc)"));
        assertTrue(s.contains("out.length < MAX_CANDIDATES"));
        assertTrue(s.contains("var MAX_CANDIDATES = 6"));
    }

    @Test
    public void script_candidatesMergeMediaAndBigFetchPaths() {
        String s = CharmHarvestHelper.buildStartScript();
        // ①URL 任意位置含 .mp4/.webm（不再锚定后缀，带 query 也算）
        assertTrue(s.contains("/\\.(mp4|webm)/i.test(e.name)"));
        // ②fetch/xhr 且 encodedBodySize ≥ 50KB，按体积降序
        assertTrue(s.contains("it === 'fetch' || it === 'xmlhttprequest'"));
        assertTrue(s.contains("encodedBodySize"));
        assertTrue(s.contains("var BIG_FETCH_BYTES = 51200"));
        assertTrue(s.contains("(b.encodedBodySize || 0) - (a.encodedBodySize || 0)"));
    }

    @Test
    public void script_separatesVideoAndImageSlots() {
        String s = CharmHarvestHelper.buildStartScript();
        // VIDEO 与 IMG 分槽回传，IMG 的 https 图不再混进 videoSrc
        assertTrue(s.contains("videoSrc: videoSrc"));
        assertTrue(s.contains("imageSrc: imageSrc"));
        assertTrue(s.contains("elemSrc(media.video)"));
        assertTrue(s.contains("elemSrc(media.img)"));
        // poster 只取 VIDEO 的 poster 属性
        assertTrue(s.contains("media.video.poster"));
    }

    @Test
    public void script_blobFallbackChunksThroughBridge() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("requestBlob: requestBlob"));
        assertTrue(s.contains("lastBlobByStatus[texts.status] = videoSrc"));
        assertTrue(s.contains("sentBlobRefs[ref]"));
        // debug20：闸门扩到 image/*（空闲态动图在 IMG 槽里）
        assertTrue(s.contains("type.indexOf('video/') !== 0 && type.indexOf('image/') !== 0"));
        assertTrue(s.contains("blob.size > MAX_BLOB_BYTES"));
        assertTrue(s.contains("var MAX_BLOB_BYTES = 8 * 1024 * 1024"));
        // 分片：9216 原始字节 → base64 恰 12288 字符（12KB），begin/chunk/end 三段
        assertTrue(s.contains("var CHUNK_RAW_BYTES = 9216"));
        assertTrue(s.contains("sendBridge('onBlobBegin'"));
        assertTrue(s.contains("sendBridge('onBlobChunk'"));
        assertTrue(s.contains("sendBridge('onBlobEnd'"));
        assertTrue(s.contains("kind: 'blobBegin'"));
        assertTrue(s.contains("kind: 'blobChunk'"));
        assertTrue(s.contains("kind: 'blobEnd'"));
    }

    @Test
    public void script_blobFallbackImageSlotAndRejectEvent() {
        String s = CharmHarvestHelper.buildStartScript();
        // image 槽的 blob 也记账，requestBlob 双槽查找（video 优先）
        assertTrue(s.contains("lastImgBlobByStatus[texts.status] = imageSrc"));
        assertTrue(s.contains("lastBlobByStatus[status] || lastImgBlobByStatus[status]"));
        // 失败不再静默：reject 事件带 reason（fetch/type/size），且失败摘除已传标记可重试
        assertTrue(s.contains("sendBridge('onBlobReject'"));
        assertTrue(s.contains("kind: 'blobReject'"));
        assertTrue(s.contains("emitReject(status, 'fetch')"));
        assertTrue(s.contains("throw { r: 'type' }"));
        assertTrue(s.contains("throw { r: 'size' }"));
        assertTrue(s.contains("delete sentBlobRefs[ref]"));
    }

    @Test
    public void script_emitsTapIdentificationFields() {
        String s = CharmHarvestHelper.buildStartScript();
        // 可点击祖先识别信息随快照上报（仅日志用途，不跳转）
        assertTrue(s.contains("tapHref: tap.href"));
        assertTrue(s.contains("tapInfo: tap.info"));
        assertTrue(s.contains("cls(n).slice(0, 80)"));
        assertTrue(s.contains(".slice(0, 20)"));
        // debug21：向上 12 层仍找不到可点击祖先时改记祖先链（chain: 前缀，
        // 每层 tag|class 前 40 字|role）
        assertTrue(s.contains("guard++ < 12"));
        assertTrue(s.contains("cls(n).slice(0, 40)"));
        assertTrue(s.contains("'chain:' + chain.join('>')"));
    }

    @Test
    public void inPageCardTapScript_step1DeepSearchesAndClicksCardItself() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // step1：快路径 querySelector + 含 shadow DOM 的 walkAll 深搜（与采集器同口径）
        assertTrue(s.contains("document.querySelector('[class*=\"status-avatar\"]')"));
        assertTrue(s.contains("function walkAll(root, out)"));
        assertTrue(s.contains("n.shadowRoot && n.shadowRoot.children"));
        assertTrue(s.contains("cls(all[i]).indexOf('status-avatar') >= 0"));
        // 找不到先不报错（没有 step1 的失败回传），继续 step2 开抽屉
        assertTrue(!s.contains("report(1, false"));
        // 对卡本体依次派发真实点击序列（bubbles/cancelable、坐标取中心），再 el.click() 兜底
        assertTrue(s.contains("['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']"));
        assertTrue(s.contains("el.dispatchEvent(ev)"));
        assertTrue(s.contains("bubbles: true, cancelable: true"));
        assertTrue(s.contains("r.left + r.width / 2"));
        assertTrue(s.contains("el.click()"));
        assertTrue(s.contains("report(step, true, brief(el))"));
        assertTrue(s.contains("clickCard(direct, 1)"));
        // step1 点中后 step2/3 报 skipped，再由 step4 等面板
        assertTrue(s.contains("report(2, false, 'skipped')"));
        assertTrue(s.contains("report(3, false, 'skipped')"));
        // 每步经 MuseCharm 桥 onTapStep 回传（kind=tapStep）
        assertTrue(s.contains("window.MuseCharm.onTapStep"));
        assertTrue(s.contains("kind: 'tapStep'"));
    }

    @Test
    public void inPageCardTapScript_step2FindsDrawerButton() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // 语义命中：aria-label/文本含「打开聊天」/「旁聊」/open chat/menu（转小写后比对）
        assertTrue(s.contains("hay.indexOf('打开聊天') >= 0"));
        assertTrue(s.contains("hay.indexOf('旁聊') >= 0"));
        assertTrue(s.contains("hay.indexOf('open chat') >= 0"));
        assertTrue(s.contains("hay.indexOf('menu') >= 0"));
        assertTrue(s.contains(".toLowerCase()"));
        // 位置兜底：左上区域（left<70、top<70）且内含 img/svg 的 button/[role=button]
        assertTrue(s.contains("r.left < 70 && r.top < 70"));
        assertTrue(s.contains("hasMedia(b)"));
        assertTrue(s.contains("e.tagName === 'BUTTON'"));
        // 找到报 brief+rect；找不到报 no-drawer-btn 且 step3 skipped 后结束
        assertTrue(s.contains("report(2, true, briefRect(drawerBtn))"));
        assertTrue(s.contains("report(2, false, 'no-drawer-btn')"));
    }

    @Test
    public void inPageCardTapScript_step3PollsAfterDrawerAndDumps() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // step3：抽屉打开后轮询约 2.5 秒（10×250ms）再找卡，找到走 clickCard(el, 3)
        assertTrue(s.contains("function seekDrawerCard(tries)"));
        assertTrue(s.contains("clickCard(el, 3)"));
        assertTrue(s.contains("tries >= 10"));
        // 仍没有：倾倒抽屉区域（左侧 85% 宽内）可点击元素 step=0（只报不点），
        // 格式 tag|class前60|文本前16|aria-label前24|w×h@x,y，最多 10 条
        assertTrue(s.contains("(window.innerWidth || 0) * 0.85"));
        assertTrue(s.contains("dumped < 10"));
        assertTrue(s.contains("report(0, false,"));
        assertTrue(s.contains("cls(e).slice(0, 60)"));
        assertTrue(s.contains("normText(e.textContent).slice(0, 16)"));
        assertTrue(s.contains("normText(aria).slice(0, 24)"));
        assertTrue(s.contains("report(3, false, 'no-card-after-drawer')"));
    }

    @Test
    public void inPageCardTapScript_step4WaitsForApprovalPanel() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // step4：点中卡后轮询约 2.5 秒等面板——可见元素文本含「审批」，
        // 或 role=dialog / [data-state="open"] 的可见弹层
        assertTrue(s.contains("t.indexOf('审批') >= 0"));
        assertTrue(s.contains("[role=\"dialog\"],[data-state=\"open\"]"));
        assertTrue(s.contains("report(4, true, 'panel')"));
        assertTrue(s.contains("report(4, false, 'panel-timeout')"));
    }

    @Test
    public void inPageCardTapScript_hasNoBorrowMainLeftovers() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // debug22 借用主会话方案已拆除：脚本不跳转、不回主会话页，
        // 也不再有 debug21 的顶部图标猜点（bestLeft/最靠右）
        assertTrue(!s.contains("borrow-main"));
        assertTrue(!s.contains("loadUrl"));
        assertTrue(!s.contains("https://muse.ai/"));
        assertTrue(!s.contains("bestLeft"));
        assertTrue(!s.contains("report(1, false, 'no-card')"));
    }

    @Test
    public void script_isReadOnlyObserver() {
        String s = CharmHarvestHelper.buildStartScript();
        assertTrue(s.contains("new MutationObserver"));
        assertTrue(s.contains("attributeFilter: ['src', 'poster', 'class']"));
        // 只读红线：不得出现改页面 DOM/样式的 API
        assertTrue(!s.contains("innerHTML"));
        assertTrue(!s.contains("appendChild"));
        assertTrue(!s.contains("removeChild"));
        assertTrue(!s.contains(".style."));
    }
}
