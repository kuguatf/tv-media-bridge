package com.kuguatf.tvmediabridge.cloud.yangshipin

/**
 * 央视频匿名直播接口当前稳定开放的公开频道（翻译自 akiralereal/iptv channels.js）。
 *
 * 字段说明：
 * - [id]：短标识，用于我们自己的路由 URL（/ysp/<id>）
 * - [name]：显示名
 * - [channelId]：央视频 cnlid 参数
 * - [livePid]：央视频 livepid 参数
 * - [defn]：清晰度档，绝大多数 fhd，极少数只认 shd（写错档位接口返回 iretcode=25）
 *
 * 不包含 10 个会员频道（世界地理/风云音乐等）—— 匿名接口一律返回「无登录信息」。
 */
data class YspChannel(
    val id: String,
    val name: String,
    val channelId: String,
    val livePid: String,
    val defn: String = "fhd",
    val logo: String = "",
)

object YspChannels {

    private const val LOGO_BASE = "https://resources.yangshipin.cn/assets/oms/image/"

    /** livePid → 台标图片路径（翻译自 akiralereal/iptv channels.js LOGOS 表）。 */
    private val LOGOS: Map<String, String> = mapOf(
        "600001859" to "202306/d57905b93540bd15f0c48230dbbbff7ee0d645ff539e38866e2d15c8b9f7dfcd", // CCTV1综合
        "600001800" to "202306/20115388de0207131af17eac86c33049b95d69eaff064e55653a1b941810a006", // CCTV2财经
        "600001801" to "202306/7b7a65c712450da3deb6ca66fbacf4f9aee00d3f20bd80eafb5ada01ec63eb3a", // CCTV3综艺
        "600001814" to "202306/f357e58fdbcc076a3d65e1f958c942b2e14f14342c60736ceed98b092d35356a", // CCTV4中文国际
        "600001818" to "202306/0a6a7138952675983a3d854df7688557b286d59aa06166edae51506f9204d655", // CCTV5体育
        "600001817" to "202306/649ad76a90bfef55b05db9fe52e006487280f619089099d5dc971e387fc6eff0", // CCTV5+体育赛事
        "600108442" to "202306/741515efda91f03f455df8a7da4ee11fa9329139c276435cf0a9e2af398d5bf2", // CCTV6电影
        "600004092" to "202306/b29af94e295ebdf646cefb68122c429b9cd921f498ca20d2d8070252536f9ff9", // CCTV7国防军事
        "600001803" to "202306/ad51de94426a0ba039e6dd6a8534ea98ecc813a6176bde87b4f18cc34d6d7590", // CCTV8电视剧
        "600004078" to "202306/2ed1b4deeca179d5db806bb941790f82eb92a1b7299c1c38fe027f95a5caee5e", // CCTV9纪录
        "600001805" to "202306/aa6157ec65188cd41826e5a2f088c3d6d153205f5f6428258d12c59999e221aa", // CCTV10科教
        "600001806" to "202306/ed12ed7c7a1034dae4350011fe039284c5d5a836506b28c9e32e3c75299625c0", // CCTV11戏曲
        "600001807" to "202306/484083cffaa40df7e659565e8cb4d1cc740158a185512114167aa21fa0c59240", // CCTV12社会与法
        "600001811" to "202306/266da7b43c03e2312186b4a999e0f060e8f15b10d2cc2c9aa32171819254cf1a", // CCTV13新闻
        "600001809" to "202306/af6b603896938dc346fbb16abfc63c12cba54b0ec9d18770a15d347d115f12d5", // CCTV14少儿
        "600001815" to "202306/2ceee92188ef684efe0d8b90839c4f3ad450d179dc64d59beff417059453af47", // CCTV15音乐
        "600098637" to "202306/53793fa7bacd3a93ff6dc5d2758418985e1f952a316c335d663b572d8bdcd74d", // CCTV16奥林匹克
        "600099502" to "202306/53793fa7bacd3a93ff6dc5d2758418985e1f952a316c335d663b572d8bdcd74d", // CCTV16 4K
        "600001810" to "202306/ddef563072f8bad2bea5b9e52674cb7b4ed50efb20c26e61994dfbdf05c1e3c0", // CCTV17农业农村
        "600002264" to "202306/3e9d06fd7244d950df5838750f1c6ac3456e172b51caca2c16d2282125b111e8", // CCTV4K超高清
        "600156816" to "202503/df543dd2e337be8bf6aa06342d8d790992f7ae47b89403606253436e40409031", // CCTV8K超高清
        "600014550" to "202306/a72dff758ca1c17cd0ecc8cedc11b893d208f409d5e6302faa0e9d298848abc3", // CGTN
        "600084704" to "202306/a8d0046a47433d952bf6ed17062deb8bd2184ba9aec0f7781df6bf9487a3ffcf", // CGTN法语
        "600084758" to "202306/bf0a820893cbaf20dd0333e27042e1ef9c8806e5b602b6a8c95af399db0bc77a", // CGTN俄语
        "600084782" to "202306/2e44e2aa3e7a1cedf07fd0ae59fe69e86a60a2632660a006e3e9e7397b2d107e", // CGTN阿拉伯语
        "600084744" to "202309/7c337e3dbe64402ec7e4678a619a4a6d95144e42f35161181ff78e143b7cf67a", // CGTN西班牙语
        "600084781" to "202309/74d3ac436a7e374879578de1d87a941fbf566d39d5632b027c5097891ed32bd5", // CGTN纪录
        "600099658" to "202306/4d549e53e6d0f632d5a633d1945280797b153e588f919221a07faa869812cc89", // CCTV风云剧场
        "600099655" to "202306/a556bd7d93ce65e18f243a8892b5604f4faa994a4897315914216a710a706208", // CCTV第一剧场
        "600099620" to "202306/5661bd04fecdb6e899f801147a22ab5d3a475bf2b62e30aec2c0023190ebc9b1", // CCTV怀旧剧场
        "600002309" to "202306/f4f23633c578beea49a3841d88d3490100f029ee349059fa532869db889872c5", // 北京卫视
        "600002521" to "202306/380ad685c0c1d5b2c902246b8d2df6d3f9b45e2837abcfe493075bbded597a31", // 江苏卫视
        "600002483" to "202306/9bd372ca292a82ce3aa08772b07efc4af1f85c21d1f268ea33440c49e9a0a488", // 东方卫视
        "600002520" to "202306/a66c836bd98ba3e41a2e9a570d4b9c50dedc6839e9de333e2e78212ad505f37e", // 浙江卫视
        "600002475" to "202306/4120e89d3079d08aa17d382f69a2308ec70839b278367763c34a34666c75cb88", // 湖南卫视
        "600002508" to "202306/7a6be5a2bb1dc53a945c016ff1f525dc4a84c51db371c15c89aa55404b0ba784", // 湖北卫视
        "600002485" to "202306/28886880a4dc0f06fb7e0a528a1def0591d61a65870e29176ede0cc92033bbfd", // 广东卫视
        "600002509" to "202306/54b7e97cb816bb223fe05f3fc44da2c7820eb66e8550c19d23100f2c414ecc38", // 广西卫视
        "600002498" to "202306/d8273ae9be698ce2db21f5b886ecac95a73429593f93713c60ed8c12c38bf0d3", // 黑龙江卫视
        "600002506" to "202306/6e060391fde0469801fc3d84dbf204b4f8d650d251f17d7595a6964c0bb99e81", // 海南卫视
        "600002531" to "202306/657651f411de2673d1770d9a78b44c1265704f7468cc41d4be7f51d630768494", // 重庆卫视
        "600002481" to "202306/d59fec04c902e3581c617136d02d4b9b8c4cbe64272781ddd3525e80c823edb7", // 深圳卫视
        "600002516" to "202306/3276a414ae0eaa0f116f2045cd913367967d0c7c1e978e8621ac3879436c6ed7", // 四川卫视
        "600002525" to "202306/74925962148a6d31c85808b6cd4e444c2a54bab393d2c5fc85e960b50e22fa86", // 河南卫视
        "600002484" to "202306/3208fe6564a293c21b711333fb3edb05bb5b406cff840573c9a8d839680a1579", // 东南卫视
        "600002490" to "202306/4eb45f4781d33d872af027dc01c941559aab55667dd99cc5c22bef7037807b13", // 贵州卫视
        "600002503" to "202306/3c760d0d00463855890e8a1864ea4a6b6dd66b90c29b4ac714a4b17c16519871", // 江西卫视
        "600002505" to "202306/ac4ed6058a87c101ae7147ebc38905d0cae047fb73fd277ee5049b84f52bda36", // 辽宁卫视
        "600002532" to "202306/f35fa04b51b1ee4984b03578b65403570868ebca03c6c01e11b097f999a58d9b", // 安徽卫视
        "600002493" to "202306/d545becdc81c60197b08c7f47380705e4665ed3fe55efc8b855e486f6e655378", // 河北卫视
        "600002513" to "202306/22d403f07a7cf5410b3ad3ddb65a11aa229a32475fac213f5344c9f0ec330ca1", // 山东卫视
        "600152137" to "202411/2642bf96eaf49fdc6b08db2cf6a3d8a7c30824bbcc199985e70e8b8846c5d14d", // 天津卫视
        "600190405" to "202411/cfe6b0f01c7e381471b774f5a9f615e1bb70b946ad658da9ed6fcae28d752881", // 吉林卫视
        "600190400" to "202411/b63ce6fd91a92076273ea2d4679bfbe367ece51a114b54b79a66bc8de5831fa0", // 陕西卫视
        "600190737" to "202411/8392c1ee75dca2a13f6dc0efa37519be4284764fecd65415a1a9f55b11534c5b", // 宁夏卫视
        "600190401" to "202411/fe60396ae9ead3125d763146d8bc1e9b51ed8e19e8dc61600e28cc0b2f2d28c7", // 内蒙古卫视
        "600190402" to "202411/907600c544719ffdaa6b6fa177d91b530dc9ce38e3dfd43a14ea7c805a7df97d", // 云南卫视
        "600190407" to "202411/d9fe4441f6adcfe9fd7ee2e45bf46d2a355b0fa48ff10dbba12978d2f8cf9780", // 山西卫视
        "600190406" to "202411/182e779878c85642049514a6e033f6be41aa8bf5f489fadc6f63dfc50863c36d", // 青海卫视
        "600190403" to "202411/37f9668cded5cc19848cfe7dcaf717de4acc47667dde656ba2646aba372eebbe", // 西藏卫视
        "600171827" to "202412/2b9301a4795c7f23b7ec7ed651d8c7df002ce8c608168970485999b03d29f783", // CETV1
        "600152138" to "202412/005fd504f809ab28ec8cdd5d34d3886f0611ddefa20ebcc0f3f7dc176ad528c7", // 新疆卫视
    )

    fun logoFor(livePid: String): String =
        LOGOS[livePid]?.let { "$LOGO_BASE$it.png" } ?: ""

    val ALL: List<YspChannel> = listOf(
        // ===== CCTV 主频道 =====
        YspChannel("cctv1", "CCTV1综合", "2024078201", "600001859"),
        YspChannel("cctv2", "CCTV2财经", "2024075401", "600001800"),
        YspChannel("cctv3", "CCTV3综艺", "2024068501", "600001801"),
        YspChannel("cctv4", "CCTV4中文国际", "2029797101", "600001814"),
        YspChannel("cctv5", "CCTV5体育", "2024078401", "600001818"),
        YspChannel("cctv5p", "CCTV5+体育赛事", "2024078001", "600001817"),
        YspChannel("cctv6", "CCTV6电影", "2013693901", "600108442"),
        YspChannel("cctv7", "CCTV7国防军事", "2024072001", "600004092"),
        YspChannel("cctv8", "CCTV8电视剧", "2029793001", "600001803"),
        YspChannel("cctv9", "CCTV9纪录", "2024078601", "600004078"),
        YspChannel("cctv10", "CCTV10科教", "2024078701", "600001805"),
        YspChannel("cctv11", "CCTV11戏曲", "2027248701", "600001806"),
        YspChannel("cctv12", "CCTV12社会与法", "2027248801", "600001807"),
        YspChannel("cctv13", "CCTV13新闻", "2029797201", "600001811"),
        YspChannel("cctv14", "CCTV14少儿", "2027248901", "600001809"),
        YspChannel("cctv15", "CCTV15音乐", "2027249001", "600001815"),
        YspChannel("cctv16", "CCTV16奥林匹克", "2027249101", "600098637"),
        YspChannel("cctv164k", "CCTV16 4K", "2027249301", "600099502"),
        YspChannel("cctv17", "CCTV17农业农村", "2027249401", "600001810"),
        YspChannel("cctv4k", "CCTV4K超高清", "2029810301", "600002264"),
        YspChannel("cctv8k", "CCTV8K超高清", "2026774101", "600156816"),

        // ===== CGTN 多语种 =====
        YspChannel("cgtn", "CGTN", "2024181701", "600014550"),
        YspChannel("cgtnfy", "CGTN法语", "2024181801", "600084704"),
        YspChannel("cgtney", "CGTN俄语", "2024181901", "600084758"),
        YspChannel("cgtnalby", "CGTN阿拉伯语", "2024182001", "600084782"),
        YspChannel("cgtnxby", "CGTN西班牙语", "2024182101", "600084744"),
        YspChannel("cgtnwyjl", "CGTN纪录", "2024182301", "600084781"),

        // ===== CCTV 剧场（shd 档） =====
        YspChannel("cctvfyjc", "CCTV风云剧场", "2025637103", "600099658", "shd"),
        YspChannel("cctvdyjc", "CCTV第一剧场", "2026874203", "600099655", "shd"),
        YspChannel("cctvhjjc", "CCTV怀旧剧场", "2026874303", "600099620", "shd"),

        // ===== 省级卫视 =====
        YspChannel("bjws", "北京卫视", "2024052703", "600002309"),
        YspChannel("jsws", "江苏卫视", "2024171103", "600002521"),
        YspChannel("dfws", "东方卫视", "2024054503", "600002483"),
        YspChannel("zjws", "浙江卫视", "2024054703", "600002520"),
        YspChannel("hnws", "湖南卫视", "2024054803", "600002475"),
        YspChannel("hbws", "湖北卫视", "2024171203", "600002508"),
        YspChannel("gdws", "广东卫视", "2024060903", "600002485"),
        YspChannel("gxws", "广西卫视", "2024060703", "600002509"),
        YspChannel("hljws", "黑龙江卫视", "2029797003", "600002498"),
        YspChannel("hnws2", "海南卫视", "2024055603", "600002506"),
        YspChannel("cqws", "重庆卫视", "2024061103", "600002531"),
        YspChannel("szws", "深圳卫视", "2024061303", "600002481"),
        YspChannel("scws", "四川卫视", "2024061403", "600002516"),
        YspChannel("henanws", "河南卫视", "2029797303", "600002525"),
        YspChannel("fjdnhz", "东南卫视", "2024061503", "600002484"),
        YspChannel("gzhws", "贵州卫视", "2024061603", "600002490"),
        YspChannel("jxws", "江西卫视", "2024061703", "600002503"),
        YspChannel("lnws", "辽宁卫视", "2024171303", "600002505"),
        YspChannel("ahws", "安徽卫视", "2024171403", "600002532"),
        YspChannel("hbws2", "河北卫视", "2024171503", "600002493"),
        YspChannel("sdws", "山东卫视", "2029787903", "600002513"),
        YspChannel("tjws", "天津卫视", "2019927003", "600152137"),
        YspChannel("jlws", "吉林卫视", "2025561503", "600190405"),
        YspChannel("shanxiws", "陕西卫视", "2029795103", "600190400"),
        YspChannel("nxws", "宁夏卫视", "2025608503", "600190737"),
        YspChannel("nmgws", "内蒙古卫视", "2025561203", "600190401"),
        YspChannel("ynws", "云南卫视", "2025561303", "600190402"),
        YspChannel("shanxiws2", "山西卫视", "2025560803", "600190407"),
        YspChannel("qhws", "青海卫视", "2025559103", "600190406"),
        YspChannel("xzws", "西藏卫视", "2025558003", "600190403"),
        YspChannel("xjws", "新疆卫视", "2019927403", "600152138"),

        // ===== 其他 =====
        YspChannel("cetv1", "CETV1", "2022823801", "600171827"),
        YspChannel("gxpd", "国学频道", "2029360403", "600213139"),
    )

    fun byId(id: String): YspChannel? = ALL.firstOrNull { it.id == id }
}
