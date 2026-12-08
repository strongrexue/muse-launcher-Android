package com.seekstars.muselauncher;

import java.util.ArrayList;
import java.util.List;

public class Account {
    public final long id;
    public String name;
    /** 文字头像：1-2 个字符或 emoji，空表示未设置（显示账号名首字）；设置图片头像后作为图片清除时的回退 */
    public String avatar = "";

    /** 图片头像：true 时使用 AvatarStore 保存的 acct_<id>.png（照片/SVG 转换而来） */
    public boolean hasImage;

    /** 自定义聊天背景图：true 时使用 BackgroundStore 保存的 bg_<id>.jpg（按账号单独设置） */
    public boolean hasBackground;

    /** 桌面快捷方式令牌：创建 pinned shortcut 时生成，启动时校验（防第三方 intent 冒开账号） */
    public String shortcutToken;
    /** 旧版单代理地址：仅作升级迁移来源与写盘镜像，新代码请用 proxyHome/proxyOutside */
    public String proxy = "";
    /** 家里代理（局域网可达地址），空 = 未配置 */
    public String proxyHome = "";
    /** 外面代理（公网可达地址），空 = 未配置 */
    public String proxyOutside = "";
    /** 代理模式：auto（默认）/ home / outside，取值见 ProxyResolver */
    public String proxyMode = ProxyResolver.MODE_AUTO;
    /** 当前生效代理（运行时解析结果，不持久化）；null = 尚未解析 */
    public String effectiveProxy;
    /** 当前生效代理来源：ProxyResolver.SOURCE_HOME / SOURCE_OUTSIDE / ""（不持久化） */
    public String effectiveSource = "";
    /** 标签（侧栏可按标签搜索） */
    public List<String> tags = new ArrayList<>();
    /** NAS 同步用的稳定字符串 id（协议层 id）；空 = 尚未分配，按需以 "acc-<本地id>" 生成 */
    public String syncId = "";
    /** 账号字段最后修改时间（同步合并按此取新，旧数据默认 0） */
    public long updatedAt;
    /** CK 最后同步确认时间（CK 独立合并，只在导入/导出确认后推进，旧数据默认 0） */
    public long ckUpdatedAt;
    /** 背景图最后修改时间（背景独立合并，旧数据默认 0） */
    public long bgUpdatedAt;
    /** 头像图片最后修改时间（头像独立合并，旧数据默认 0） */
    public long avatarUpdatedAt;
    /** 登录态：运行时从 CookieManager 探测，不持久化 */
    public boolean logged;

    public Account(long id, String name) {
        this.id = id;
        this.name = name;
    }
}
