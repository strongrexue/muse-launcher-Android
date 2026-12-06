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
    public void cardTapScript_stepsAndBridgeReport() {
        String s = CharmHarvestHelper.buildCardTapScript();
        // 页内触发：step1点头部头像/状态入口，step2轮询点「审批」/approvals
        assertTrue(s.contains("[class*=\"status-avatar\"]"));
        assertTrue(s.contains("[class*=\"avatar\"]"));
        assertTrue(s.contains("审批"));
        assertTrue(s.contains("approvals"));
        assertTrue(s.contains("setInterval"));
        // 每步经 MuseCharm 桥 onTapStep 回传（kind=tapStep）
        assertTrue(s.contains("window.MuseCharm.onTapStep"));
        assertTrue(s.contains("kind: 'tapStep'"));
        assertTrue(s.contains("report(1,"));
        assertTrue(s.contains("report(2,"));
    }

    @Test
    public void cardTapScript_fallbackAndDumpMode() {
        String s = CharmHarvestHelper.buildCardTapScript();
        // debug21 兜底：顶部（top<70、高 ≤72）内含 img/svg 的可点击元素取最靠右
        assertTrue(s.contains("querySelectorAll('a,button,[role=\"button\"]')"));
        assertTrue(s.contains("fr.top < 70"));
        assertTrue(s.contains("fr.height > 72"));
        assertTrue(s.contains("querySelector('img,svg')"));
        assertTrue(s.contains("fr.left > bestLeft"));
        // 成功回传带 brief+rect
        assertTrue(s.contains("report(1, true, briefRect(target))"));
        // 倾倒模式：顶部（top<90）可点击元素逐个 step=0 回传，最多 10 条，
        // 字段为 tag|class前60|文本前16|aria-label前24|w×h@x,y
        assertTrue(s.contains("report(0, false"));
        assertTrue(s.contains("dumped < 10"));
        assertTrue(s.contains("dr.top < 90"));
        assertTrue(s.contains("cls(de).slice(0, 60)"));
        assertTrue(s.contains(".slice(0, 16)"));
        assertTrue(s.contains(".slice(0, 24)"));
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
