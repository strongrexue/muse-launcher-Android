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
        // debug29：step1 改轮询——最多约 3 秒、每 300ms 重搜一次；
        // 全程无卡才报 step1 card-timeout（宿主据此回滚面板模式）
        assertTrue(s.contains("function seekCard(tries)"));
        assertTrue(s.contains("setTimeout(function () { seekCard(tries + 1); }, 300)"));
        assertTrue(s.contains("if (tries >= 10)"));
        assertTrue(s.contains("report(1, false, 'card-timeout')"));
        assertTrue(s.contains("seekCard(0)"));
        // debug30：命中 status-avatar 外框后改点最内层头像——先在容器
        // 后代里找 video/img（优先 hatch-muse-charm-media），以媒体中心
        // elementFromPoint 取最内层命中；无媒体找 button/[role=button]，
        // 再没有才退回容器本身
        assertTrue(s.contains("function cardClickTarget(card)"));
        assertTrue(s.contains("walkAll(card, []).slice(1)"));
        assertTrue(s.contains("e.tagName !== 'VIDEO' && e.tagName !== 'IMG'"));
        assertTrue(s.contains("cls(e).indexOf('hatch-muse-charm-media') >= 0"));
        assertTrue(s.contains("media = media || firstMedia"));
        assertTrue(s.contains("document.elementFromPoint("));
        assertTrue(s.contains("r.left + r.width / 2, r.top + r.height / 2"));
        assertTrue(s.contains("isStrictDescendant(card, hit)"));
        assertTrue(s.contains("b.tagName === 'BUTTON' || role === 'button'"));
        assertTrue(s.contains("return card;"));
        // 对最终目标依次派发真实点击序列（bubbles/cancelable、坐标取
        // 中心），再 el.click() 兜底；detail 带最终目标 tag|class 前 40
        assertTrue(s.contains("var target = cardClickTarget(el)"));
        assertTrue(s.contains("fireClickSequence(target)"));
        assertTrue(s.contains("['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']"));
        assertTrue(s.contains("el.dispatchEvent(ev)"));
        assertTrue(s.contains("bubbles: true, cancelable: true"));
        assertTrue(s.contains("r.left + r.width / 2"));
        assertTrue(s.contains("el.click()"));
        assertTrue(s.contains(
                "report(step, true, (target.tagName || '') + '|' + cls(target).slice(0, 40))"));
        // debug29：主流程改由 seekCard 轮询命中后 clickCard(el, 1)
        assertTrue(s.contains("if (el) { clickCard(el, 1); return; }"));
        // step1 点中后 step2/3 报 skipped，再由 step4 等面板
        assertTrue(s.contains("report(2, false, 'skipped')"));
        assertTrue(s.contains("report(3, false, 'skipped')"));
        // 每步经 MuseCharm 桥 onTapStep 回传（kind=tapStep）
        assertTrue(s.contains("window.MuseCharm.onTapStep"));
        assertTrue(s.contains("kind: 'tapStep'"));
    }

    @Test
    public void inPageCardTapScript_step2SurveysTopAndBottomBarsOnly() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // 可点击集合：A / BUTTON / [role=button] / [role=tab]
        assertTrue(s.contains("function isSurveyClickable(e)"));
        assertTrue(s.contains("e.tagName === 'A' || e.tagName === 'BUTTON'"));
        assertTrue(s.contains("role === 'button' || role === 'tab'"));
        // 两区口径：顶部栏 top<64 且高≤72（且与视口相交）；底部栏 bottom>innerHeight-70
        assertTrue(s.contains("var ih = window.innerHeight || 0"));
        assertTrue(s.contains("r.top < 64 && r.height <= 72 && r.bottom > 0"));
        assertTrue(s.contains("r.bottom > ih - 70 && r.top < ih"));
        // 标题 pill 排除：class 含 bg-fill-blur-thick 的 BUTTON 不进名单
        // （debug23 就是误点它才弹出旁聊任务列表的）
        assertTrue(s.contains(
                "e.tagName === 'BUTTON' && cls(e).indexOf('bg-fill-blur-thick') >= 0"));
        // 排序与上限：顶部按 left 升序在前、底部按 left 升序在后，合计上限 14 条
        assertTrue(s.contains("return a.r.left - b.r.left"));
        assertTrue(s.contains("top.concat(bottom).slice(0, 14)"));
        // 逐个 step=0 回传，格式 tag|class前40|文本前16|aria前20|href前48|w×h@x,y（含 href 抓取）
        assertTrue(s.contains("function surveyBars()"));
        assertTrue(s.contains("report(0, false,"));
        assertTrue(s.contains("cls(p.e).slice(0, 40)"));
        assertTrue(s.contains("normText(p.e.textContent).slice(0, 16)"));
        assertTrue(s.contains("normText(ariaOf(p.e)).slice(0, 20)"));
        assertTrue(s.contains("e.getAttribute('href')"));
        assertTrue(s.contains("hrefOf(p.e).slice(0, 48)"));
        // step2 只测绘：测绘函数体内没有任何点击调用
        String survey = s.substring(s.indexOf("function surveyBars()"),
                s.indexOf("function findNamedEntry("));
        assertTrue(!survey.contains(".click("));
        assertTrue(!survey.contains("fireClickSequence"));
    }

    @Test
    public void inPageCardTapScript_step3ClicksOnlyNamedEntry() {
        String s = CharmHarvestHelper.buildInPageCardTapScript();
        // 精确命名命中：文本/aria/href 任一含「审批」/「预定任务」/approvals/scheduled
        assertTrue(s.contains("function findNamedEntry(picked)"));
        assertTrue(s.contains("hay.indexOf('审批') >= 0"));
        assertTrue(s.contains("hay.indexOf('预定任务') >= 0"));
        assertTrue(s.contains("hay.indexOf('approvals') >= 0"));
        assertTrue(s.contains("hay.indexOf('scheduled') >= 0"));
        assertTrue(s.contains(".toLowerCase()"));
        // 命中才派发点击序列并报 step3 ok，随后走 step4 等面板
        assertTrue(s.contains("fireClickSequence(entry)"));
        assertTrue(s.contains("report(3, true, briefRect(entry))"));
        // 无命中报 no-named-entry 且不点任何东西（主流程里唯一的点击点在命中分支内）
        assertTrue(s.contains("report(3, false, 'no-named-entry')"));
        assertTrue(s.contains("if (!entry)"));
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
    public void panelCloseScript_findsPanelThenCloseButtonOrEscape() {
        String s = CharmHarvestHelper.buildPanelCloseScript();
        // 与探针同口径找面板：可见弹层含「预定任务」（+「审批」/dialog）
        assertTrue(s.contains("txt.indexOf('预定任务')"));
        assertTrue(s.contains("txt.indexOf('审批')"));
        assertTrue(s.contains("e.getAttribute('role') === 'dialog'"));
        assertTrue(s.contains("area < bestArea"));
        // 先点面板内关闭按钮（aria/文本含 关闭/Close），兜底 Escape
        assertTrue(s.contains("/关闭|close/i"));
        assertTrue(s.contains("b.click()"));
        assertTrue(s.contains("key: 'Escape'"));
        assertTrue(s.contains("document.dispatchEvent"));
        // 找到并派发 → 返回 '1'；没找到面板 → '0'（宿主据此立即退出）
        assertTrue(s.contains("return '1'"));
        assertTrue(s.contains("return '0'"));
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
        // debug23 抽屉路线已整条删除：找抽屉/开抽屉/抽屉内找卡/抽屉倾倒
        // 及其失败 detail 都不得残留（用片段断言，避免测试源码里出现整词）
        assertTrue(!s.contains("findDrawerButton"));
        assertTrue(!s.contains("seekDrawerCard"));
        assertTrue(!s.contains("dumpDrawerClickables"));
        assertTrue(!s.contains("after-drawer"));
        assertTrue(!s.contains("drawer-btn"));
        assertTrue(!s.contains("打开聊天"));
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
