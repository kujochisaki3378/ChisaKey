package com.padkeyext.data.symbol

import com.padkeyext.data.db.SymbolUsageEntity
import com.padkeyext.data.pinyin.PinyinSegmenter

data class SymbolEntry(
    val symbol: String,
    val name: String,
    val category: Int,
    val aliases: List<String>,
    val radicals: List<String> = emptyList(),
    val pinyin: String = "",
    val emojiGroup: String = "",
    val subGroup: String = ""
)

object SymbolRepository {

    const val CAT_FREQUENT = 0
    const val CAT_PUNCT = 1
    const val CAT_MATH = 2
    const val CAT_GREEK = 3
    const val CAT_UNIT = 4
    const val CAT_SHAPE = 5
    const val CAT_ARROW = 6
    const val CAT_RADICAL = 7
    const val CAT_EMOJI = 8
    const val CAT_KAOMOJI = 9
    const val CAT_KANA = 10
    const val CAT_CUSTOM = 11

    val categories: List<String> = listOf(
        "常用", "标点", "数学", "希腊", "单位", "图形", "箭头", "拆字", "表情", "颜文", "假名", "自定"
    )

    private val starterFrequentSymbols = listOf(
        "，", "。", "？", "！", "、", "：", "……", "（）", "“”", "《》", "【】", "「」",
        "@", "#", "-", "_", "/", "~", "→", "≈", "≠", "×", "℃", "★"
    )

    val allSymbols: List<SymbolEntry> = listOf(
        // 1: 标点（完整覆盖日常中文标点 + 26键上滑全部英文/编程符号 + 常用序号角标）
        SymbolEntry("，", "中文逗号", CAT_PUNCT, listOf("douhao", "dh", "comma")),
        SymbolEntry("。", "中文句号", CAT_PUNCT, listOf("juhao", "jh", "period")),
        SymbolEntry("？", "中文问号", CAT_PUNCT, listOf("wenhao", "wh", "question")),
        SymbolEntry("！", "中文感叹号", CAT_PUNCT, listOf("gantanhao", "gth", "excl")),
        SymbolEntry("：", "中文冒号", CAT_PUNCT, listOf("maohao", "mh", "colon")),
        SymbolEntry("；", "中文分号", CAT_PUNCT, listOf("fenhao", "fh", "semicolon")),
        SymbolEntry("、", "顿号", CAT_PUNCT, listOf("dunhao", "dh")),
        SymbolEntry("“”", "双引号", CAT_PUNCT, listOf("shuangyinhao", "syh", "yinhao", "quote")),
        SymbolEntry("‘’", "单引号", CAT_PUNCT, listOf("danyinhao", "dyh", "quote")),
        SymbolEntry("（）", "圆括号", CAT_PUNCT, listOf("kuohao", "kh", "yuankuohao", "paren")),
        SymbolEntry("——", "长破折号", CAT_PUNCT, listOf("pozhehao", "pzh", "dash", "em")),
        SymbolEntry("……", "省略号", CAT_PUNCT, listOf("shenglvehao", "slh", "ellipsis")),
        SymbolEntry("《》", "书名号", CAT_PUNCT, listOf("shuminghao", "smh", "book")),
        SymbolEntry("【】", "方头括号", CAT_PUNCT, listOf("kuohao", "kh", "fangtou")),
        SymbolEntry("「」", "直角引号", CAT_PUNCT, listOf("yinhao", "yh", "quote", "zhijiao")),
        SymbolEntry("『』", "双直角", CAT_PUNCT, listOf("shuangzhijiao", "szj", "quote")),
        SymbolEntry("～", "波浪号", CAT_PUNCT, listOf("bolanghao", "blh", "tilde")),
        SymbolEntry("·", "间隔号", CAT_PUNCT, listOf("jiangehao", "jgh", "dot")),
        SymbolEntry("￥", "人民币", CAT_PUNCT, listOf("renminbi", "rmb", "yuan")),
        SymbolEntry("—", "单破折号", CAT_PUNCT, listOf("pozhehao", "dash")),
        // 英文 / 编程常用符号（与 26 键上滑完全对齐，方便 9/14/18 键一键输入）
        SymbolEntry("!", "半角感叹", CAT_PUNCT, listOf("gantan", "bang")),
        SymbolEntry("@", "艾特", CAT_PUNCT, listOf("at", "aite", "email")),
        SymbolEntry("#", "井号", CAT_PUNCT, listOf("jinghao", "jh", "hash")),
        SymbolEntry("$", "美元符号", CAT_PUNCT, listOf("meiyuan", "dollar")),
        SymbolEntry("%", "百分号", CAT_PUNCT, listOf("baifenhao", "bfh", "percent")),
        SymbolEntry("^", "脱字符", CAT_PUNCT, listOf("caret", "cifang")),
        SymbolEntry("&", "与号", CAT_PUNCT, listOf("and", "yuhao", "amp")),
        SymbolEntry("*", "星号", CAT_PUNCT, listOf("xinghao", "xh", "star")),
        SymbolEntry("()", "英文括号", CAT_PUNCT, listOf("paren", "kh")),
        SymbolEntry("(", "左括号", CAT_PUNCT, listOf("zuokuohao", "lparen")),
        SymbolEntry(")", "右括号", CAT_PUNCT, listOf("youkuohao", "rparen")),
        SymbolEntry("-", "减号连字", CAT_PUNCT, listOf("jianhao", "minus", "hyphen")),
        SymbolEntry("_", "下划线", CAT_PUNCT, listOf("xiahuaxian", "xhx", "underscore")),
        SymbolEntry("+", "加号", CAT_PUNCT, listOf("jiahao", "plus")),
        SymbolEntry("=", "等号", CAT_PUNCT, listOf("denghao", "eq")),
        SymbolEntry("[]", "方括号", CAT_PUNCT, listOf("fangkuohao", "fkh", "bracket")),
        SymbolEntry("[", "左方括号", CAT_PUNCT, listOf("lbracket")),
        SymbolEntry("]", "右方括号", CAT_PUNCT, listOf("rbracket")),
        SymbolEntry("{}", "花括号", CAT_PUNCT, listOf("huakuohao", "hkh", "brace")),
        SymbolEntry("{", "左花括号", CAT_PUNCT, listOf("lbrace")),
        SymbolEntry("}", "右花括号", CAT_PUNCT, listOf("rbrace")),
        SymbolEntry("\\", "反斜杠", CAT_PUNCT, listOf("fanxiegang", "fxg", "backslash")),
        SymbolEntry("|", "竖线", CAT_PUNCT, listOf("shuxian", "sx", "pipe")),
        SymbolEntry(";", "半角分号", CAT_PUNCT, listOf("semi")),
        SymbolEntry(":", "半角冒号", CAT_PUNCT, listOf("colon")),
        SymbolEntry("'", "半角单引", CAT_PUNCT, listOf("apos")),
        SymbolEntry("\"", "半角双引", CAT_PUNCT, listOf("dquote")),
        SymbolEntry(",", "半角逗号", CAT_PUNCT, listOf("comma")),
        SymbolEntry(".", "半角句点", CAT_PUNCT, listOf("dot", "point")),
        SymbolEntry("/", "斜杠", CAT_PUNCT, listOf("xiegang", "xg", "slash")),
        SymbolEntry("?", "半角问号", CAT_PUNCT, listOf("qmark")),
        SymbolEntry("<>", "尖括号", CAT_PUNCT, listOf("jiankuohao", "jkh")),
        SymbolEntry("<", "小于号", CAT_PUNCT, listOf("xiaoyu", "lt")),
        SymbolEntry(">", "大于号", CAT_PUNCT, listOf("dayu", "gt")),
        SymbolEntry("~", "半角波浪", CAT_PUNCT, listOf("tilde")),
        SymbolEntry("`", "反引号", CAT_PUNCT, listOf("fanyinhao", "backtick")),
        // 排版 / 序号 / 常用角标
        SymbolEntry("※", "星标", CAT_PUNCT, listOf("xingbiao", "xb", "mark")),
        SymbolEntry("•", "项目圆点", CAT_PUNCT, listOf("yuandian", "yd", "bullet")),
        SymbolEntry("°", "度数角分", CAT_PUNCT, listOf("du", "deg", "degree")),
        SymbolEntry("§", "章节号", CAT_PUNCT, listOf("zhangjie", "zj", "section")),
        SymbolEntry("¶", "段落号", CAT_PUNCT, listOf("duanluo", "dl", "pilcrow")),
        SymbolEntry("†", "剑号", CAT_PUNCT, listOf("jianhao", "jh", "dagger")),
        SymbolEntry("‡", "双剑号", CAT_PUNCT, listOf("shuangjian", "sjh", "ddagger")),
        SymbolEntry("①", "圆圈1", CAT_PUNCT, listOf("yi", "1", "xuhao")),
        SymbolEntry("②", "圆圈2", CAT_PUNCT, listOf("er", "2", "xuhao")),
        SymbolEntry("③", "圆圈3", CAT_PUNCT, listOf("san", "3", "xuhao")),
        SymbolEntry("④", "圆圈4", CAT_PUNCT, listOf("si", "4", "xuhao")),
        SymbolEntry("⑤", "圆圈5", CAT_PUNCT, listOf("wu", "5", "xuhao")),
        SymbolEntry("⑥", "圆圈6", CAT_PUNCT, listOf("liu", "6", "xuhao")),
        SymbolEntry("⑦", "圆圈7", CAT_PUNCT, listOf("qi", "7", "xuhao")),
        SymbolEntry("⑧", "圆圈8", CAT_PUNCT, listOf("ba", "8", "xuhao")),
        SymbolEntry("⑨", "圆圈9", CAT_PUNCT, listOf("jiu", "9", "xuhao")),
        SymbolEntry("⑩", "圆圈10", CAT_PUNCT, listOf("shi", "10", "xuhao")),
        SymbolEntry("Ⅰ", "罗马1", CAT_PUNCT, listOf("luoma", "roman", "1")),
        SymbolEntry("Ⅱ", "罗马2", CAT_PUNCT, listOf("luoma", "roman", "2")),
        SymbolEntry("Ⅲ", "罗马3", CAT_PUNCT, listOf("luoma", "roman", "3")),
        SymbolEntry("Ⅳ", "罗马4", CAT_PUNCT, listOf("luoma", "roman", "4")),
        SymbolEntry("Ⅴ", "罗马5", CAT_PUNCT, listOf("luoma", "roman", "5")),
        SymbolEntry("\u3000", "全角空格", CAT_PUNCT, listOf("quanjiaokongge", "qjkg", "kongge", "space")),
        SymbolEntry("\u200B", "零宽空格", CAT_PUNCT, listOf("lingkuankongge", "lkkg", "kongge", "zwsp")),

        // 2: 数学与逻辑
        SymbolEntry("∫", "积分", CAT_MATH, listOf("jifen", "jf", "integral")),
        SymbolEntry("∑", "求和", CAT_MATH, listOf("qiuhe", "qh", "sum")),
        SymbolEntry("∏", "连乘", CAT_MATH, listOf("liancheng", "lc", "prod")),
        SymbolEntry("√", "根号", CAT_MATH, listOf("genhao", "gh", "sqrt", "kaifang")),
        SymbolEntry("∂", "偏导", CAT_MATH, listOf("piandao", "pd", "partial")),
        SymbolEntry("∇", "梯度算子", CAT_MATH, listOf("tidu", "td", "nabla", "sandu")),
        SymbolEntry("ℏ", "约化普朗克", CAT_MATH, listOf("hbar", "pulangke", "plk")),
        SymbolEntry("∞", "无穷", CAT_MATH, listOf("wuqiong", "wq", "infinity")),
        SymbolEntry("∝", "正比", CAT_MATH, listOf("zhengbi", "zb", "prop")),
        SymbolEntry("⊥", "垂直", CAT_MATH, listOf("chuizhi", "cz", "perp")),
        SymbolEntry("∥", "平行", CAT_MATH, listOf("pingxing", "px", "parallel")),
        SymbolEntry("∠", "角", CAT_MATH, listOf("jiao", "angle")),
        SymbolEntry("⌒", "弧", CAT_MATH, listOf("hu", "arc")),
        SymbolEntry("∴", "所以", CAT_MATH, listOf("suoyi", "sy", "therefore")),
        SymbolEntry("∵", "因为", CAT_MATH, listOf("yinwei", "yw", "because")),
        SymbolEntry("∀", "任意", CAT_MATH, listOf("renyi", "ry", "forall")),
        SymbolEntry("∃", "存在", CAT_MATH, listOf("cunzai", "cz", "exists")),
        SymbolEntry("∅", "空集", CAT_MATH, listOf("kongji", "kj", "emptyset")),
        SymbolEntry("∈", "属于", CAT_MATH, listOf("shuyu", "sy", "in")),
        SymbolEntry("∉", "不属于", CAT_MATH, listOf("bushuyu", "bsy", "notin")),
        SymbolEntry("⊂", "真子集", CAT_MATH, listOf("ziji", "zj", "subset")),
        SymbolEntry("⊃", "包含", CAT_MATH, listOf("baohan", "bh", "supset")),
        SymbolEntry("⊆", "子集", CAT_MATH, listOf("ziji", "subseteq")),
        SymbolEntry("⊇", "包含于", CAT_MATH, listOf("baohan", "supseteq")),
        SymbolEntry("∪", "并集", CAT_MATH, listOf("bingji", "bj", "cup")),
        SymbolEntry("∩", "交集", CAT_MATH, listOf("jiaoji", "jj", "cap")),
        SymbolEntry("±", "正负", CAT_MATH, listOf("zhengfu", "zf", "pm")),
        SymbolEntry("∓", "负正", CAT_MATH, listOf("fuzheng", "fz", "mp")),
        SymbolEntry("×", "乘号", CAT_MATH, listOf("chenghao", "ch", "mul")),
        SymbolEntry("÷", "除号", CAT_MATH, listOf("chuhao", "ch", "div")),
        SymbolEntry("≈", "约等于", CAT_MATH, listOf("yuedengyu", "ydy", "approx")),
        SymbolEntry("≠", "不等", CAT_MATH, listOf("budeng", "bd", "neq")),
        SymbolEntry("≤", "小于等", CAT_MATH, listOf("xiaoyudengyu", "xydy", "le")),
        SymbolEntry("≥", "大于等", CAT_MATH, listOf("dayudengyu", "dydy", "ge")),
        SymbolEntry("≡", "恒等于", CAT_MATH, listOf("hengdengyu", "hdy", "equiv")),
        SymbolEntry("≅", "全等", CAT_MATH, listOf("quandeng", "qd", "cong")),
        SymbolEntry("≃", "渐近等", CAT_MATH, listOf("jianjin", "jj", "simeq")),
        SymbolEntry("≒", "约等号", CAT_MATH, listOf("yuedeng", "yd")),
        SymbolEntry("≪", "远小于", CAT_MATH, listOf("yuanxiaoyu", "yxy", "ll")),
        SymbolEntry("≫", "远大于", CAT_MATH, listOf("yuandayu", "ydy", "gg")),
        SymbolEntry("⊕", "直和异或", CAT_MATH, listOf("yihuo", "yh", "zhihe", "oplus")),
        SymbolEntry("⊗", "张量积", CAT_MATH, listOf("zhangliangji", "zlj", "otimes")),

        // 3: 希腊字母（全套大小写 + 西里尔 Ф）
        SymbolEntry("α", "alpha·阿尔法", CAT_GREEK, listOf("alpha", "aerfa", "aef")),
        SymbolEntry("β", "beta·贝塔", CAT_GREEK, listOf("beta", "beita", "bt")),
        SymbolEntry("γ", "gamma·伽马", CAT_GREEK, listOf("gamma", "gama", "gm")),
        SymbolEntry("δ", "delta·德尔塔", CAT_GREEK, listOf("delta", "deerta", "det")),
        SymbolEntry("ε", "epsilon·艾普西隆", CAT_GREEK, listOf("epsilon", "aipuxilong", "apxl")),
        SymbolEntry("ζ", "zeta·泽塔", CAT_GREEK, listOf("zeta", "zeita", "zt")),
        SymbolEntry("η", "eta·伊塔", CAT_GREEK, listOf("eta", "yita", "yt")),
        SymbolEntry("θ", "theta·西塔", CAT_GREEK, listOf("theta", "xita", "xt")),
        SymbolEntry("ι", "iota·约塔", CAT_GREEK, listOf("iota", "yaota", "yt")),
        SymbolEntry("κ", "kappa·卡帕", CAT_GREEK, listOf("kappa", "kapa", "kp")),
        SymbolEntry("λ", "lambda·兰姆达", CAT_GREEK, listOf("lambda", "lanmuda", "lmd")),
        SymbolEntry("μ", "mu·缪", CAT_GREEK, listOf("mu", "miu", "micro", "wei")),
        SymbolEntry("ν", "nu·纽", CAT_GREEK, listOf("nu", "niu")),
        SymbolEntry("ξ", "xi·克西", CAT_GREEK, listOf("xi", "kesai", "kexi", "kx")),
        SymbolEntry("ο", "omicron·奥密克戎", CAT_GREEK, listOf("omicron", "oumikexilong")),
        SymbolEntry("π", "pi·派", CAT_GREEK, listOf("pi", "pai")),
        SymbolEntry("ρ", "rho·肉", CAT_GREEK, listOf("rho", "rou")),
        SymbolEntry("σ", "sigma·西格玛", CAT_GREEK, listOf("sigma", "xigema", "xgm")),
        SymbolEntry("τ", "tau·套", CAT_GREEK, listOf("tau", "tao")),
        SymbolEntry("υ", "upsilon·宇普西隆", CAT_GREEK, listOf("upsilon", "yupuxilong")),
        SymbolEntry("φ", "phi·斐", CAT_GREEK, listOf("phi", "fai")),
        SymbolEntry("χ", "chi·凯", CAT_GREEK, listOf("chi", "kai")),
        SymbolEntry("ψ", "psi·普赛", CAT_GREEK, listOf("psi", "pusai", "ps")),
        SymbolEntry("ω", "omega·欧米伽", CAT_GREEK, listOf("omega", "oumiga", "omg")),
        SymbolEntry("Α", "Alpha·大写", CAT_GREEK, listOf("alpha", "aerfa", "daxie")),
        SymbolEntry("Β", "Beta·大写", CAT_GREEK, listOf("beta", "beita", "daxie")),
        SymbolEntry("Γ", "Gamma·大写", CAT_GREEK, listOf("gamma", "gama", "daxie")),
        SymbolEntry("Δ", "Delta·大写", CAT_GREEK, listOf("delta", "deerta", "zengliang", "daxie")),
        SymbolEntry("Ε", "Epsilon·大写", CAT_GREEK, listOf("epsilon", "aipuxilong")),
        SymbolEntry("Ζ", "Zeta·大写", CAT_GREEK, listOf("zeta", "zeita")),
        SymbolEntry("Η", "Eta·大写", CAT_GREEK, listOf("eta", "yita")),
        SymbolEntry("Θ", "Theta·大写", CAT_GREEK, listOf("theta", "xita")),
        SymbolEntry("Ι", "Iota·大写", CAT_GREEK, listOf("iota", "yaota")),
        SymbolEntry("Κ", "Kappa·大写", CAT_GREEK, listOf("kappa", "kapa")),
        SymbolEntry("Λ", "Lambda·大写", CAT_GREEK, listOf("lambda", "lanmuda")),
        SymbolEntry("Μ", "Mu·大写", CAT_GREEK, listOf("mu", "miu")),
        SymbolEntry("Ν", "Nu·大写", CAT_GREEK, listOf("nu", "niu")),
        SymbolEntry("Ξ", "Xi·大写", CAT_GREEK, listOf("xi", "kesai")),
        SymbolEntry("Ο", "Omicron·大写", CAT_GREEK, listOf("omicron")),
        SymbolEntry("Π", "Pi·大写", CAT_GREEK, listOf("pi", "pai")),
        SymbolEntry("Ρ", "Rho·大写", CAT_GREEK, listOf("rho", "rou")),
        SymbolEntry("Σ", "Sigma·大写", CAT_GREEK, listOf("sigma", "xigema")),
        SymbolEntry("Τ", "Tau·大写", CAT_GREEK, listOf("tau", "tao")),
        SymbolEntry("Υ", "Upsilon·大写", CAT_GREEK, listOf("upsilon")),
        SymbolEntry("Φ", "Phi·大写", CAT_GREEK, listOf("phi", "fai", "citongliang")),
        SymbolEntry("Χ", "Chi·大写", CAT_GREEK, listOf("chi", "kai")),
        SymbolEntry("Ψ", "Psi·大写", CAT_GREEK, listOf("psi", "pusai")),
        SymbolEntry("Ω", "Omega·欧姆大写", CAT_GREEK, listOf("omega", "oumu", "om", "oumiga")),
        SymbolEntry("Ф", "西里尔Ef", CAT_GREEK, listOf("ef", "efu", "xilier", "phi", "fai")),

        // 4: 单位、货币与标识
        SymbolEntry("K", "开尔文", CAT_UNIT, listOf("kaierwen", "kew", "kelvin", "wendu")),
        SymbolEntry("℃", "摄氏度", CAT_UNIT, listOf("sheshidu", "ssd", "celsius", "du")),
        SymbolEntry("℉", "华氏度", CAT_UNIT, listOf("huashidu", "hsd", "fahrenheit")),
        SymbolEntry("Å", "埃(长度)", CAT_UNIT, listOf("ai", "angstrom", "changdu")),
        SymbolEntry("µm", "微米", CAT_UNIT, listOf("weimi", "wm", "um", "micron")),
        SymbolEntry("㎡", "平方米", CAT_UNIT, listOf("pingfangmi", "pfm", "m2")),
        SymbolEntry("㎥", "立方米", CAT_UNIT, listOf("lifangmi", "lfm", "m3")),
        SymbolEntry("㎞", "千米", CAT_UNIT, listOf("qianmi", "qm", "km")),
        SymbolEntry("㎜", "毫米", CAT_UNIT, listOf("haomi", "hm", "mm")),
        SymbolEntry("㎏", "千克", CAT_UNIT, listOf("qianke", "qk", "kg")),
        SymbolEntry("㎖", "毫升", CAT_UNIT, listOf("haosheng", "hs", "ml")),
        SymbolEntry("㏒", "对数log", CAT_UNIT, listOf("duishu", "ds", "log")),
        SymbolEntry("㏑", "自然对数ln", CAT_UNIT, listOf("duishu", "ln")),
        SymbolEntry("‰", "千分号", CAT_UNIT, listOf("qianfenhao", "qfh", "permille")),
        SymbolEntry("‱", "万分号", CAT_UNIT, listOf("wanfenhao", "wfh", "bp")),
        SymbolEntry("€", "欧元", CAT_UNIT, listOf("ouyuan", "oy", "euro", "eur")),
        SymbolEntry("£", "英镑", CAT_UNIT, listOf("yingbang", "yb", "pound", "gbp")),
        SymbolEntry("¥", "人民币日元", CAT_UNIT, listOf("renminbi", "rmb", "riyuan", "yen", "cny", "jpy")),
        SymbolEntry("$", "美元", CAT_UNIT, listOf("meiyuan", "my", "dollar", "usd")),
        SymbolEntry("¢", "美分", CAT_UNIT, listOf("meifen", "mf", "cent")),
        SymbolEntry("₹", "卢比", CAT_UNIT, listOf("lubi", "lb", "rupee", "inr")),
        SymbolEntry("₽", "卢布", CAT_UNIT, listOf("lubu", "lb", "ruble", "rub")),
        SymbolEntry("₩", "韩元", CAT_UNIT, listOf("hanyuan", "hy", "won", "krw")),
        SymbolEntry("₿", "比特币", CAT_UNIT, listOf("bitebi", "btb", "bitcoin", "btc")),
        SymbolEntry("™", "商标TM", CAT_UNIT, listOf("shangbiao", "sb", "tm", "trademark")),
        SymbolEntry("®", "注册商标", CAT_UNIT, listOf("zhuce", "zc", "reg")),
        SymbolEntry("©", "版权", CAT_UNIT, listOf("banquan", "bq", "copyright")),
        SymbolEntry("℠", "服务商标", CAT_UNIT, listOf("fuwu", "sm")),
        SymbolEntry("№", "编号", CAT_UNIT, listOf("bianhao", "bh", "no")),

        // 5: 图形、星标、心形与音乐
        SymbolEntry("△", "空心三角", CAT_SHAPE, listOf("sanjiao", "sj", "triangle", "delta")),
        SymbolEntry("▲", "实心三角", CAT_SHAPE, listOf("sanjiao", "sj", "triangle", "up")),
        SymbolEntry("▽", "倒三角", CAT_SHAPE, listOf("daosanjiao", "dsj", "triangle")),
        SymbolEntry("▼", "实心倒三角", CAT_SHAPE, listOf("daosanjiao", "dsj", "down")),
        SymbolEntry("◁", "左三角", CAT_SHAPE, listOf("zuosanjiao", "zsj")),
        SymbolEntry("▷", "右三角", CAT_SHAPE, listOf("yousanjiao", "ysj", "play")),
        SymbolEntry("○", "空心圆", CAT_SHAPE, listOf("yuanquan", "yq", "circle")),
        SymbolEntry("●", "实心圆", CAT_SHAPE, listOf("shixinyuan", "sxy", "dot", "circle")),
        SymbolEntry("◎", "同心圆", CAT_SHAPE, listOf("tongxinyuan", "txy", "target")),
        SymbolEntry("◌", "虚线圆", CAT_SHAPE, listOf("xuxianyuan", "xxy")),
        SymbolEntry("□", "空心方框", CAT_SHAPE, listOf("fangkuang", "fk", "square")),
        SymbolEntry("■", "实心方块", CAT_SHAPE, listOf("fangkuai", "fk", "square")),
        SymbolEntry("▢", "圆角方框", CAT_SHAPE, listOf("fangkuang", "fk")),
        SymbolEntry("◇", "空心菱形", CAT_SHAPE, listOf("lingxing", "lx", "diamond")),
        SymbolEntry("◆", "实心菱形", CAT_SHAPE, listOf("lingxing", "lx", "diamond")),
        SymbolEntry("◈", "双菱形", CAT_SHAPE, listOf("lingxing", "lx")),
        SymbolEntry("☆", "空心星", CAT_SHAPE, listOf("xingxing", "xx", "wujiaoxing", "wjx", "star")),
        SymbolEntry("★", "实心星", CAT_SHAPE, listOf("xingxing", "xx", "wujiaoxing", "wjx", "star")),
        SymbolEntry("✦", "四角星", CAT_SHAPE, listOf("sijiaoxing", "sjx", "xingxing", "star")),
        SymbolEntry("✧", "空心四角星", CAT_SHAPE, listOf("sijiaoxing", "sjx", "xingxing")),
        SymbolEntry("✩", "描边星", CAT_SHAPE, listOf("xingxing", "xx", "star")),
        SymbolEntry("♡", "空心桃心", CAT_SHAPE, listOf("aixin", "ax", "taoxin", "tx", "heart", "love")),
        SymbolEntry("♥", "实心红心", CAT_SHAPE, listOf("aixin", "ax", "hongxin", "hx", "heart")),
        SymbolEntry("❥", "斜心", CAT_SHAPE, listOf("aixin", "ax", "heart")),
        SymbolEntry("♪", "音符", CAT_SHAPE, listOf("yinfu", "yf", "music", "note")),
        SymbolEntry("♫", "双音符", CAT_SHAPE, listOf("yinfu", "yf", "music")),
        SymbolEntry("♬", "连音符", CAT_SHAPE, listOf("yinfu", "yf", "music")),
        SymbolEntry("♭", "降号", CAT_SHAPE, listOf("jianghao", "jh", "flat")),
        SymbolEntry("♯", "升号", CAT_SHAPE, listOf("shenghao", "sh", "sharp")),
        SymbolEntry("♂", "男性符号", CAT_SHAPE, listOf("nan", "male")),
        SymbolEntry("♀", "女性符号", CAT_SHAPE, listOf("nv", "female")),
        SymbolEntry("✓", "对勾", CAT_SHAPE, listOf("duigou", "dg", "duihao", "check")),
        SymbolEntry("✗", "叉号", CAT_SHAPE, listOf("chahao", "ch", "cuohao", "cross")),
        SymbolEntry("✕", "乘叉", CAT_SHAPE, listOf("chahao", "ch", "cross")),
        SymbolEntry("✚", "十字徽", CAT_SHAPE, listOf("shizi", "sz", "plus")),
        SymbolEntry("❖", "菱形花", CAT_SHAPE, listOf("linghua", "lh")),
        SymbolEntry("✿", "小花", CAT_SHAPE, listOf("xiaohua", "xh", "hua", "flower")),

        // 6: 箭头制表
        SymbolEntry("→", "右箭头", CAT_ARROW, listOf("right", "arrow", "jiantou", "jt", "you")),
        SymbolEntry("←", "左箭头", CAT_ARROW, listOf("left", "arrow", "jiantou", "jt", "zuo")),
        SymbolEntry("↑", "上箭头", CAT_ARROW, listOf("up", "arrow", "jiantou", "jt", "shang")),
        SymbolEntry("↓", "下箭头", CAT_ARROW, listOf("down", "arrow", "jiantou", "jt", "xia")),
        SymbolEntry("↔", "双向", CAT_ARROW, listOf("shuangxiang", "sx", "arrow", "jiantou", "jt")),
        SymbolEntry("↕", "上下双", CAT_ARROW, listOf("shangxia", "sx", "arrow", "jiantou", "jt")),
        SymbolEntry("⇒", "推出", CAT_ARROW, listOf("tuichu", "tc", "implies", "jiantou", "jt")),
        SymbolEntry("⇐", "左推", CAT_ARROW, listOf("zuotui", "zt", "jiantou", "jt")),
        SymbolEntry("⇔", "等价", CAT_ARROW, listOf("dengjia", "dj", "iff", "jiantou", "jt")),
        SymbolEntry("↗", "右上", CAT_ARROW, listOf("youshang", "ys", "jiantou", "jt")),
        SymbolEntry("↘", "右下", CAT_ARROW, listOf("youxia", "yx", "jiantou", "jt")),
        SymbolEntry("┌", "左上角", CAT_ARROW, listOf("zhibiao", "zb", "box")),
        SymbolEntry("┐", "右上角", CAT_ARROW, listOf("zhibiao", "zb", "box")),
        SymbolEntry("└", "左下角", CAT_ARROW, listOf("zhibiao", "zb", "box")),
        SymbolEntry("┘", "右下角", CAT_ARROW, listOf("zhibiao", "zb", "box")),
        SymbolEntry("─", "横线", CAT_ARROW, listOf("hengxian", "hx", "zhibiao", "zb")),
        SymbolEntry("│", "竖线", CAT_ARROW, listOf("shuxian", "sx", "zhibiao", "zb")),
        SymbolEntry("├", "左T", CAT_ARROW, listOf("zuot", "zhibiao", "zb")),
        SymbolEntry("┤", "右T", CAT_ARROW, listOf("yout", "zhibiao", "zb")),
        SymbolEntry("┼", "十字", CAT_ARROW, listOf("shizi", "sz", "zhibiao", "zb")),

        // 7: 拆字生僻 — 常用部首
        SymbolEntry("氵", "三点水", CAT_RADICAL, listOf("sandianshui", "sds", "shui", "bushou"), listOf("shui")),
        SymbolEntry("讠", "言字旁", CAT_RADICAL, listOf("yanzipang", "yzp", "yan", "bushou"), listOf("yan")),
        SymbolEntry("钅", "金字旁", CAT_RADICAL, listOf("jinzipang", "jzp", "jin", "bushou"), listOf("jin")),
        SymbolEntry("阝", "双耳旁", CAT_RADICAL, listOf("shuangepang", "sep", "er", "bushou"), listOf("er")),
        SymbolEntry("彳", "双人旁", CAT_RADICAL, listOf("shuangrenpang", "srp", "ren", "chi", "bushou"), listOf("ren")),
        SymbolEntry("艹", "草字头", CAT_RADICAL, listOf("caozitou", "czt", "cao", "bushou"), listOf("cao")),
        SymbolEntry("宀", "宝盖头", CAT_RADICAL, listOf("baogaitou", "bgt", "bao", "bushou"), listOf("bao")),
        SymbolEntry("广", "广字旁", CAT_RADICAL, listOf("guangzipang", "gzp", "guang", "bushou"), listOf("guang")),
        SymbolEntry("疒", "病字旁", CAT_RADICAL, listOf("bingzipang", "bzp", "bing", "bushou"), listOf("bing")),
        SymbolEntry("辶", "走之底", CAT_RADICAL, listOf("zouzhidi", "zzd", "zou", "bushou"), listOf("zou")),
        SymbolEntry("犭", "反犬旁", CAT_RADICAL, listOf("fanquanpang", "fqp", "quan", "bushou"), listOf("quan")),
        SymbolEntry("饣", "食字旁", CAT_RADICAL, listOf("shizipang", "szp", "shi", "bushou"), listOf("shi")),
        SymbolEntry("纟", "绞丝旁", CAT_RADICAL, listOf("jiaosipang", "jsp", "si", "bushou"), listOf("si")),
        SymbolEntry("禾", "禾木旁", CAT_RADICAL, listOf("hemupang", "hmp", "he", "bushou"), listOf("he")),
        SymbolEntry("竹", "竹字头", CAT_RADICAL, listOf("zhuzitou", "zzt", "zhu", "bushou"), listOf("zhu")),

        // 7: 拆字生僻 — 叠字
        SymbolEntry("龘", "dá·三龙", CAT_RADICAL, listOf("da", "3long", "sanlong", "longlonglong"), listOf("long", "long", "long")),
        SymbolEntry("犇", "bēn·三牛", CAT_RADICAL, listOf("ben", "3niu", "sanniu", "niuniuniu"), listOf("niu", "niu", "niu")),
        SymbolEntry("淼", "miǎo·三水", CAT_RADICAL, listOf("miao", "3shui", "sanshui", "shuishuishui"), listOf("shui", "shui", "shui")),
        SymbolEntry("焱", "yàn·三火", CAT_RADICAL, listOf("yan", "3huo", "sanhuo", "huohuohuo"), listOf("huo", "huo", "huo")),
        SymbolEntry("垚", "yáo·三土", CAT_RADICAL, listOf("yao", "3tu", "santu", "tututu"), listOf("tu", "tu", "tu")),
        SymbolEntry("鑫", "xīn·三金", CAT_RADICAL, listOf("xin", "3jin", "sanjin", "jinjinjin"), listOf("jin", "jin", "jin")),
        SymbolEntry("森", "sēn·三木", CAT_RADICAL, listOf("sen", "3mu", "sanmu", "mumumu"), listOf("mu", "mu", "mu")),
        SymbolEntry("磊", "lěi·三石", CAT_RADICAL, listOf("lei", "3shi", "sanshi", "shishishi"), listOf("shi", "shi", "shi")),
        SymbolEntry("晶", "jīng·三日", CAT_RADICAL, listOf("jing", "3ri", "sanri", "ririri"), listOf("ri", "ri", "ri")),
        SymbolEntry("骉", "biāo·三马", CAT_RADICAL, listOf("biao", "3ma", "sanma", "mamama"), listOf("ma", "ma", "ma")),
        SymbolEntry("鱻", "xiān·三鱼", CAT_RADICAL, listOf("xian", "3yu", "sanyu", "yuyuyu"), listOf("yu", "yu", "yu")),
        SymbolEntry("轟", "hōng·三车", CAT_RADICAL, listOf("hong", "3che", "sanche", "checheche"), listOf("che", "che", "che")),
        SymbolEntry("猋", "biāo·三犬", CAT_RADICAL, listOf("biao", "3quan", "sanquan", "quanquanquan"), listOf("quan", "quan", "quan")),
        SymbolEntry("羴", "shān·三羊", CAT_RADICAL, listOf("shan", "3yang", "sanyang", "yangyangyang"), listOf("yang", "yang", "yang")),
        SymbolEntry("毳", "cuì·三毛", CAT_RADICAL, listOf("cui", "3mao", "sanmao", "maomaomao"), listOf("mao", "mao", "mao")),
        SymbolEntry("矗", "chù·三直", CAT_RADICAL, listOf("chu", "3zhi", "sanzhi", "zhizhizhi"), listOf("zhi", "zhi", "zhi")),
        SymbolEntry("掱", "pá·三手", CAT_RADICAL, listOf("pa", "3shou", "sanshou", "shoushoushou"), listOf("shou", "shou", "shou")),
        SymbolEntry("惢", "suǒ·三心", CAT_RADICAL, listOf("suo", "3xin", "sanxin", "xinxinxin"), listOf("xin", "xin", "xin")),
        SymbolEntry("叒", "ruò·三又", CAT_RADICAL, listOf("ruo", "3you", "sanyou", "youyouyou"), listOf("you", "you", "you")),
        SymbolEntry("叕", "zhuó·四又", CAT_RADICAL, listOf("zhuo", "4you", "siyou", "youyouyouyou"), listOf("you", "you", "you", "you")),
        SymbolEntry("燚", "yì·四火", CAT_RADICAL, listOf("yi", "4huo", "sihuo", "huohuohuohuo"), listOf("huo", "huo", "huo", "huo")),
        SymbolEntry("㵘", "màn·四水", CAT_RADICAL, listOf("man", "4shui", "sishui"), listOf("shui", "shui", "shui", "shui")),
        SymbolEntry("朤", "lǎng·四月", CAT_RADICAL, listOf("lang", "4yue", "siyue"), listOf("yue", "yue", "yue", "yue")),
        SymbolEntry("靐", "bìng·三雷", CAT_RADICAL, listOf("bing", "3lei", "sanlei"), listOf("lei", "lei", "lei")),
        SymbolEntry("麤", "cū·三鹿", CAT_RADICAL, listOf("cu", "3lu", "sanlu"), listOf("lu", "lu", "lu")),
        SymbolEntry("飍", "xiū·三风", CAT_RADICAL, listOf("xiu", "3feng", "sanfeng"), listOf("feng", "feng", "feng")),
        SymbolEntry("贔", "bì·三贝", CAT_RADICAL, listOf("bi", "3bei", "sanbei"), listOf("bei", "bei", "bei")),
        SymbolEntry("姦", "jiān·三女", CAT_RADICAL, listOf("jian", "3nv", "sannv"), listOf("nv", "nv", "nv")),
        SymbolEntry("聶", "niè·三耳", CAT_RADICAL, listOf("nie", "3er", "saner"), listOf("er", "er", "er")),
        SymbolEntry("瞐", "mò·三目", CAT_RADICAL, listOf("mo", "3mu", "sanmu"), listOf("mu", "mu", "mu")),
        SymbolEntry("喆", "zhé·双吉", CAT_RADICAL, listOf("zhe", "2ji", "shuangji", "jiji"), listOf("ji", "ji")),
        SymbolEntry("沝", "zhuǐ·双水", CAT_RADICAL, listOf("zhui", "2shui", "shuangshui", "shuishui"), listOf("shui", "shui")),
        SymbolEntry("圭", "guī·双土", CAT_RADICAL, listOf("gui", "2tu", "shuangtu", "tutu"), listOf("tu", "tu")),
        SymbolEntry("昌", "chāng·双日", CAT_RADICAL, listOf("chang", "2ri", "shuangri", "riri"), listOf("ri", "ri")),
        SymbolEntry("奻", "nuán·双女", CAT_RADICAL, listOf("nuan", "2nv", "shuangnv", "nvnv"), listOf("nv", "nv")),

        // 7: 拆字生僻 — 常用部首拼写生僻字 / 人名用字
        SymbolEntry("曌", "zhào·明空", CAT_RADICAL, listOf("zhao", "mingkong"), listOf("ming", "kong")),
        SymbolEntry("昱", "yù·日立", CAT_RADICAL, listOf("yu", "rili"), listOf("ri", "li")),
        SymbolEntry("旻", "mín·日文", CAT_RADICAL, listOf("min", "riwen"), listOf("ri", "wen")),
        SymbolEntry("晟", "shèng·日成", CAT_RADICAL, listOf("sheng", "richeng"), listOf("ri", "cheng")),
        SymbolEntry("昕", "xīn·日斤", CAT_RADICAL, listOf("xin", "rijin"), listOf("ri", "jin")),
        SymbolEntry("昳", "yì·日失", CAT_RADICAL, listOf("yi", "rishi"), listOf("ri", "shi")),
        SymbolEntry("昫", "xù·日句", CAT_RADICAL, listOf("xu", "riju"), listOf("ri", "ju")),
        SymbolEntry("晿", "chēng·日昌", CAT_RADICAL, listOf("cheng", "richang"), listOf("ri", "chang")),
        SymbolEntry("曻", "shēng·日升", CAT_RADICAL, listOf("sheng", "risheng"), listOf("ri", "sheng")),
        SymbolEntry("曦", "xī·日羲", CAT_RADICAL, listOf("xi", "rixi"), listOf("ri", "xi")),
        SymbolEntry("昀", "yún·日匀", CAT_RADICAL, listOf("yun", "riyun"), listOf("ri", "yun")),
        SymbolEntry("晔", "yè·日华", CAT_RADICAL, listOf("ye", "rihua"), listOf("ri", "hua")),
        SymbolEntry("杳", "yǎo·木日", CAT_RADICAL, listOf("yao", "muri"), listOf("mu", "ri")),
        SymbolEntry("杲", "gǎo·日木", CAT_RADICAL, listOf("gao", "rimu"), listOf("ri", "mu")),
        SymbolEntry("琞", "shèng·王明", CAT_RADICAL, listOf("sheng", "wangming"), listOf("wang", "ming")),
        SymbolEntry("玊", "sù·王玉", CAT_RADICAL, listOf("su", "wangyu"), listOf("wang", "yu")),
        SymbolEntry("瑾", "jǐn·王堇", CAT_RADICAL, listOf("jin", "wangjin"), listOf("wang", "jin")),
        SymbolEntry("瑜", "yú·王俞", CAT_RADICAL, listOf("yu", "wangyu"), listOf("wang", "yu")),
        SymbolEntry("璇", "xuán·王旋", CAT_RADICAL, listOf("xuan", "wangxuan"), listOf("wang", "xuan")),
        SymbolEntry("璟", "jǐng·王景", CAT_RADICAL, listOf("jing", "wangjing"), listOf("wang", "jing")),
        SymbolEntry("琪", "qí·王其", CAT_RADICAL, listOf("qi", "wangqi"), listOf("wang", "qi")),
        SymbolEntry("珩", "héng·王行", CAT_RADICAL, listOf("heng", "wangxing"), listOf("wang", "xing")),
        SymbolEntry("珏", "jué·王玉", CAT_RADICAL, listOf("jue", "wangyu"), listOf("wang", "yu")),
        SymbolEntry("璀", "cuǐ·王崔", CAT_RADICAL, listOf("cui", "wangcui"), listOf("wang", "cui")),
        SymbolEntry("璨", "càn·王粲", CAT_RADICAL, listOf("can", "wangcan"), listOf("wang", "can")),
        SymbolEntry("翀", "chōng·羽中", CAT_RADICAL, listOf("chong", "yuzhong"), listOf("yu", "zhong")),
        SymbolEntry("淦", "gàn·水金", CAT_RADICAL, listOf("gan", "shuijin"), listOf("shui", "jin")),
        SymbolEntry("沐", "mù·水木", CAT_RADICAL, listOf("mu", "shuimu"), listOf("shui", "mu")),
        SymbolEntry("沄", "yún·水云", CAT_RADICAL, listOf("yun", "shuiyun"), listOf("shui", "yun")),
        SymbolEntry("汖", "pìn·水山", CAT_RADICAL, listOf("pin", "shuishan"), listOf("shui", "shan")),
        SymbolEntry("汢", "nè·水土", CAT_RADICAL, listOf("ne", "shuitu"), listOf("shui", "tu")),
        SymbolEntry("潋", "liàn·水敛", CAT_RADICAL, listOf("lian", "shuilian"), listOf("shui", "lian")),
        SymbolEntry("滟", "yàn·水艳", CAT_RADICAL, listOf("yan", "shuiyan"), listOf("shui", "yan")),
        SymbolEntry("瀛", "yíng·水嬴", CAT_RADICAL, listOf("ying", "shuiying"), listOf("shui", "ying")),
        SymbolEntry("滂", "pāng·水旁", CAT_RADICAL, listOf("pang", "shuipang"), listOf("shui", "pang")),
        SymbolEntry("沱", "tuó·水它", CAT_RADICAL, listOf("tuo", "shuita"), listOf("shui", "ta")),
        SymbolEntry("炑", "mù·火木", CAT_RADICAL, listOf("mu", "huomu"), listOf("huo", "mu")),
        SymbolEntry("熠", "yì·火习", CAT_RADICAL, listOf("yi", "huoxi"), listOf("huo", "xi")),
        SymbolEntry("烨", "yè·火华", CAT_RADICAL, listOf("ye", "huohua"), listOf("huo", "hua")),
        SymbolEntry("煜", "yù·火昱", CAT_RADICAL, listOf("yu", "huoyu"), listOf("huo", "yu")),
        SymbolEntry("炜", "wěi·火韦", CAT_RADICAL, listOf("wei", "huowei"), listOf("huo", "wei")),
        SymbolEntry("炫", "xuàn·火玄", CAT_RADICAL, listOf("xuan", "huoxuan"), listOf("huo", "xuan")),
        SymbolEntry("煊", "xuān·火宣", CAT_RADICAL, listOf("xuan", "huoxuan"), listOf("huo", "xuan")),
        SymbolEntry("宸", "chén·宝辰", CAT_RADICAL, listOf("chen", "baochen"), listOf("bao", "chen")),
        SymbolEntry("宥", "yòu·宝有", CAT_RADICAL, listOf("you", "baoyou"), listOf("bao", "you")),
        SymbolEntry("轩", "xuān·车干", CAT_RADICAL, listOf("xuan", "chegan"), listOf("che", "gan")),
        SymbolEntry("皓", "hào·白告", CAT_RADICAL, listOf("hao", "baigao"), listOf("bai", "gao")),
        SymbolEntry("峻", "jùn·山俊", CAT_RADICAL, listOf("jun", "shanjun"), listOf("shan", "jun")),
        SymbolEntry("岚", "lán·山风", CAT_RADICAL, listOf("lan", "shanfeng"), listOf("shan", "feng")),
        SymbolEntry("嵘", "róng·山荣", CAT_RADICAL, listOf("rong", "shanrong"), listOf("shan", "rong")),
        SymbolEntry("峥", "zhēng·山争", CAT_RADICAL, listOf("zheng", "shanzheng"), listOf("shan", "zheng")),
        SymbolEntry("巍", "wēi·山魏", CAT_RADICAL, listOf("wei", "shanwei"), listOf("shan", "wei")),
        SymbolEntry("磐", "pán·般石", CAT_RADICAL, listOf("pan", "banshi"), listOf("ban", "shi")),
        SymbolEntry("砺", "lì·石厉", CAT_RADICAL, listOf("li", "shili"), listOf("shi", "li")),
        SymbolEntry("砾", "lì·石乐", CAT_RADICAL, listOf("li", "shile"), listOf("shi", "le")),
        SymbolEntry("铭", "míng·金名", CAT_RADICAL, listOf("ming", "jinming"), listOf("jin", "ming")),
        SymbolEntry("钧", "jūn·金匀", CAT_RADICAL, listOf("jun", "jinyun"), listOf("jin", "yun")),
        SymbolEntry("铠", "kǎi·金岂", CAT_RADICAL, listOf("kai", "jinqi"), listOf("jin", "qi")),
        SymbolEntry("铄", "shuò·金乐", CAT_RADICAL, listOf("shuo", "jinle"), listOf("jin", "le")),
        SymbolEntry("铮", "zhēng·金争", CAT_RADICAL, listOf("zheng", "jinzheng"), listOf("jin", "zheng")),
        SymbolEntry("钰", "yù·金玉", CAT_RADICAL, listOf("yu", "jinyu"), listOf("jin", "yu")),
        SymbolEntry("锦", "jǐn·金帛", CAT_RADICAL, listOf("jin", "jinbo"), listOf("jin", "bo")),
        SymbolEntry("霖", "lín·雨林", CAT_RADICAL, listOf("lin", "yulin"), listOf("yu", "lin")),
        SymbolEntry("霁", "jì·雨齐", CAT_RADICAL, listOf("ji", "yuqi"), listOf("yu", "qi")),
        SymbolEntry("霄", "xiāo·雨肖", CAT_RADICAL, listOf("xiao", "yuxiao"), listOf("yu", "xiao")),
        SymbolEntry("霆", "tíng·雨廷", CAT_RADICAL, listOf("ting", "yuting"), listOf("yu", "ting")),
        SymbolEntry("霏", "fēi·雨非", CAT_RADICAL, listOf("fei", "yufei"), listOf("yu", "fei")),
        SymbolEntry("霓", "ní·雨儿", CAT_RADICAL, listOf("ni", "yuer"), listOf("yu", "er")),
        SymbolEntry("霭", "ǎi·雨蔼", CAT_RADICAL, listOf("ai", "yuai"), listOf("yu", "ai")),
        SymbolEntry("霰", "xiàn·雨散", CAT_RADICAL, listOf("xian", "yusan"), listOf("yu", "san")),
        SymbolEntry("耄", "mào·老毛", CAT_RADICAL, listOf("mao", "laomao"), listOf("lao", "mao")),
        SymbolEntry("耋", "dié·老至", CAT_RADICAL, listOf("die", "laozhi"), listOf("lao", "zhi")),
        SymbolEntry("饕", "tāo·号食", CAT_RADICAL, listOf("tao", "taotie", "haoshi"), listOf("hao", "shi")),
        SymbolEntry("餮", "tiè·殄食", CAT_RADICAL, listOf("tie", "taotie", "tianshi"), listOf("tian", "shi")),
        SymbolEntry("菡", "hàn·草函", CAT_RADICAL, listOf("han", "caohan"), listOf("cao", "han")),
        SymbolEntry("萏", "dàn·草臽", CAT_RADICAL, listOf("dan", "caoxian"), listOf("cao", "xian")),
        SymbolEntry("氤", "yīn·气因", CAT_RADICAL, listOf("yin", "qiyin"), listOf("qi", "yin")),
        SymbolEntry("氲", "yūn·气昷", CAT_RADICAL, listOf("yun", "qiwen"), listOf("qi", "wen")),
        SymbolEntry("魑", "chī·鬼离", CAT_RADICAL, listOf("chi", "guili"), listOf("gui", "li")),
        SymbolEntry("魅", "mèi·鬼未", CAT_RADICAL, listOf("mei", "guiwei"), listOf("gui", "wei")),
        SymbolEntry("魍", "wǎng·鬼罔", CAT_RADICAL, listOf("wang", "guiwang"), listOf("gui", "wang")),
        SymbolEntry("魉", "liǎng·鬼两", CAT_RADICAL, listOf("liang", "guiliang"), listOf("gui", "liang")),
        SymbolEntry("亍", "chù·单步", CAT_RADICAL, listOf("chu", "chichu"), listOf("er", "ding")),
        SymbolEntry("踯", "zhí·足郑", CAT_RADICAL, listOf("zhi", "zuzheng"), listOf("zu", "zheng")),
        SymbolEntry("躅", "zhú·足蜀", CAT_RADICAL, listOf("zhu", "zushu"), listOf("zu", "shu")),
        SymbolEntry("龃", "jǔ·齿且", CAT_RADICAL, listOf("ju", "chiqie"), listOf("chi", "qie")),
        SymbolEntry("龉", "yǔ·齿吾", CAT_RADICAL, listOf("yu", "chiwu"), listOf("chi", "wu")),
        SymbolEntry("貔", "pí·豸比", CAT_RADICAL, listOf("pi", "zhibi"), listOf("zhi", "bi")),
        SymbolEntry("貅", "xiū·豸休", CAT_RADICAL, listOf("xiu", "zhixiu"), listOf("zhi", "xiu")),
        SymbolEntry("哿", "gě·加可", CAT_RADICAL, listOf("ge", "jiake"), listOf("jia", "ke")),
        SymbolEntry("翛", "xiāo·攸羽", CAT_RADICAL, listOf("xiao", "youyu"), listOf("you", "yu")),

        // 10: 假名与日语常用符号
        SymbolEntry("あ", "a·あ", CAT_KANA, listOf("a", "hiragana", "jiaming")),
        SymbolEntry("い", "i·い", CAT_KANA, listOf("i", "hiragana", "jiaming")),
        SymbolEntry("う", "u·う", CAT_KANA, listOf("u", "hiragana", "jiaming")),
        SymbolEntry("え", "e·え", CAT_KANA, listOf("e", "hiragana", "jiaming")),
        SymbolEntry("お", "o·お", CAT_KANA, listOf("o", "hiragana", "jiaming")),
        SymbolEntry("か", "ka·か", CAT_KANA, listOf("ka", "hiragana")),
        SymbolEntry("き", "ki·き", CAT_KANA, listOf("ki", "hiragana")),
        SymbolEntry("く", "ku·く", CAT_KANA, listOf("ku", "hiragana")),
        SymbolEntry("け", "ke·け", CAT_KANA, listOf("ke", "hiragana")),
        SymbolEntry("こ", "ko·こ", CAT_KANA, listOf("ko", "hiragana")),
        SymbolEntry("さ", "sa·さ", CAT_KANA, listOf("sa", "hiragana")),
        SymbolEntry("し", "shi·し", CAT_KANA, listOf("shi", "si", "hiragana")),
        SymbolEntry("す", "su·す", CAT_KANA, listOf("su", "hiragana")),
        SymbolEntry("せ", "se·せ", CAT_KANA, listOf("se", "hiragana")),
        SymbolEntry("そ", "so·そ", CAT_KANA, listOf("so", "hiragana")),
        SymbolEntry("た", "ta·た", CAT_KANA, listOf("ta", "hiragana")),
        SymbolEntry("ち", "chi·ち", CAT_KANA, listOf("chi", "ti", "hiragana")),
        SymbolEntry("つ", "tsu·つ", CAT_KANA, listOf("tsu", "tu", "hiragana")),
        SymbolEntry("て", "te·て", CAT_KANA, listOf("te", "hiragana")),
        SymbolEntry("と", "to·と", CAT_KANA, listOf("to", "hiragana")),
        SymbolEntry("な", "na·な", CAT_KANA, listOf("na", "hiragana")),
        SymbolEntry("に", "ni·に", CAT_KANA, listOf("ni", "hiragana")),
        SymbolEntry("ぬ", "nu·ぬ", CAT_KANA, listOf("nu", "hiragana")),
        SymbolEntry("ね", "ne·ね", CAT_KANA, listOf("ne", "hiragana")),
        SymbolEntry("の", "no·の", CAT_KANA, listOf("no", "hiragana")),
        SymbolEntry("は", "ha·は", CAT_KANA, listOf("ha", "hiragana")),
        SymbolEntry("ひ", "hi·ひ", CAT_KANA, listOf("hi", "hiragana")),
        SymbolEntry("ふ", "fu·ふ", CAT_KANA, listOf("fu", "hu", "hiragana")),
        SymbolEntry("へ", "he·へ", CAT_KANA, listOf("he", "hiragana")),
        SymbolEntry("ほ", "ho·ほ", CAT_KANA, listOf("ho", "hiragana")),
        SymbolEntry("ま", "ma·ま", CAT_KANA, listOf("ma", "hiragana")),
        SymbolEntry("み", "mi·み", CAT_KANA, listOf("mi", "hiragana")),
        SymbolEntry("む", "mu·む", CAT_KANA, listOf("mu", "hiragana")),
        SymbolEntry("め", "me·め", CAT_KANA, listOf("me", "hiragana")),
        SymbolEntry("も", "mo·も", CAT_KANA, listOf("mo", "hiragana")),
        SymbolEntry("や", "ya·や", CAT_KANA, listOf("ya", "hiragana")),
        SymbolEntry("ゆ", "yu·ゆ", CAT_KANA, listOf("yu", "hiragana")),
        SymbolEntry("よ", "yo·よ", CAT_KANA, listOf("yo", "hiragana")),
        SymbolEntry("ら", "ra·ら", CAT_KANA, listOf("ra", "hiragana")),
        SymbolEntry("り", "ri·り", CAT_KANA, listOf("ri", "hiragana")),
        SymbolEntry("る", "ru·る", CAT_KANA, listOf("ru", "hiragana")),
        SymbolEntry("れ", "re·れ", CAT_KANA, listOf("re", "hiragana")),
        SymbolEntry("ろ", "ro·ろ", CAT_KANA, listOf("ro", "hiragana")),
        SymbolEntry("わ", "wa·わ", CAT_KANA, listOf("wa", "hiragana")),
        SymbolEntry("を", "wo·を", CAT_KANA, listOf("wo", "hiragana")),
        SymbolEntry("ん", "n·ん", CAT_KANA, listOf("n", "nn", "hiragana")),
        SymbolEntry("ア", "a·ア", CAT_KANA, listOf("a", "katakana", "jiaming")),
        SymbolEntry("イ", "i·イ", CAT_KANA, listOf("i", "katakana")),
        SymbolEntry("ウ", "u·ウ", CAT_KANA, listOf("u", "katakana")),
        SymbolEntry("エ", "e·エ", CAT_KANA, listOf("e", "katakana")),
        SymbolEntry("オ", "o·オ", CAT_KANA, listOf("o", "katakana")),
        SymbolEntry("カ", "ka·カ", CAT_KANA, listOf("ka", "katakana")),
        SymbolEntry("キ", "ki·キ", CAT_KANA, listOf("ki", "katakana")),
        SymbolEntry("ク", "ku·ク", CAT_KANA, listOf("ku", "katakana")),
        SymbolEntry("ケ", "ke·ケ", CAT_KANA, listOf("ke", "katakana")),
        SymbolEntry("コ", "ko·コ", CAT_KANA, listOf("ko", "katakana")),
        SymbolEntry("サ", "sa·サ", CAT_KANA, listOf("sa", "katakana")),
        SymbolEntry("シ", "shi·シ", CAT_KANA, listOf("shi", "si", "katakana")),
        SymbolEntry("ス", "su·ス", CAT_KANA, listOf("su", "katakana")),
        SymbolEntry("セ", "se·セ", CAT_KANA, listOf("se", "katakana")),
        SymbolEntry("ソ", "so·ソ", CAT_KANA, listOf("so", "katakana")),
        SymbolEntry("タ", "ta·タ", CAT_KANA, listOf("ta", "katakana")),
        SymbolEntry("チ", "chi·チ", CAT_KANA, listOf("chi", "ti", "katakana")),
        SymbolEntry("ツ", "tsu·ツ", CAT_KANA, listOf("tsu", "tu", "katakana")),
        SymbolEntry("テ", "te·テ", CAT_KANA, listOf("te", "katakana")),
        SymbolEntry("ト", "to·ト", CAT_KANA, listOf("to", "katakana")),
        SymbolEntry("ナ", "na·ナ", CAT_KANA, listOf("na", "katakana")),
        SymbolEntry("ニ", "ni·ニ", CAT_KANA, listOf("ni", "katakana")),
        SymbolEntry("ヌ", "nu·ヌ", CAT_KANA, listOf("nu", "katakana")),
        SymbolEntry("ネ", "ne·ネ", CAT_KANA, listOf("ne", "katakana")),
        SymbolEntry("ノ", "no·ノ", CAT_KANA, listOf("no", "katakana")),
        SymbolEntry("ハ", "ha·ハ", CAT_KANA, listOf("ha", "katakana")),
        SymbolEntry("ヒ", "hi·ヒ", CAT_KANA, listOf("hi", "katakana")),
        SymbolEntry("フ", "fu·フ", CAT_KANA, listOf("fu", "hu", "katakana")),
        SymbolEntry("ヘ", "he·ヘ", CAT_KANA, listOf("he", "katakana")),
        SymbolEntry("ホ", "ho·ホ", CAT_KANA, listOf("ho", "katakana")),
        SymbolEntry("マ", "ma·マ", CAT_KANA, listOf("ma", "katakana")),
        SymbolEntry("ミ", "mi·ミ", CAT_KANA, listOf("mi", "katakana")),
        SymbolEntry("ム", "mu·ム", CAT_KANA, listOf("mu", "katakana")),
        SymbolEntry("メ", "me·メ", CAT_KANA, listOf("me", "katakana")),
        SymbolEntry("モ", "mo·モ", CAT_KANA, listOf("mo", "katakana")),
        SymbolEntry("ヤ", "ya·ヤ", CAT_KANA, listOf("ya", "katakana")),
        SymbolEntry("ユ", "yu·ユ", CAT_KANA, listOf("yu", "katakana")),
        SymbolEntry("ヨ", "yo·ヨ", CAT_KANA, listOf("yo", "katakana")),
        SymbolEntry("ラ", "ra·ラ", CAT_KANA, listOf("ra", "katakana")),
        SymbolEntry("リ", "ri·リ", CAT_KANA, listOf("ri", "katakana")),
        SymbolEntry("ル", "ru·ル", CAT_KANA, listOf("ru", "katakana")),
        SymbolEntry("レ", "re·レ", CAT_KANA, listOf("re", "katakana")),
        SymbolEntry("ロ", "ro·ロ", CAT_KANA, listOf("ro", "katakana")),
        SymbolEntry("ワ", "wa·ワ", CAT_KANA, listOf("wa", "katakana")),
        SymbolEntry("ヲ", "wo·ヲ", CAT_KANA, listOf("wo", "katakana")),
        SymbolEntry("ン", "n·ン", CAT_KANA, listOf("n", "nn", "katakana")),
        SymbolEntry("々", "叠字号", CAT_KANA, listOf("noma", "onajiku", "jiaming")),
        SymbolEntry("〆", "しめ", CAT_KANA, listOf("shime", "jiaming")),
        SymbolEntry("ヶ", "ヶ", CAT_KANA, listOf("ke", "ka", "jiaming")),
        SymbolEntry("〒", "邮编", CAT_KANA, listOf("yuubin", "youbian", "jiaming")),
        SymbolEntry("ー", "长音符", CAT_KANA, listOf("choonpu", "changyin", "jiaming"))
    )

    private val bySymbolMap: Map<String, SymbolEntry> = allSymbols.associateBy { it.symbol }

    private val vSymbolPool: List<SymbolEntry> = allSymbols.filter {
        it.category in CAT_PUNCT..CAT_ARROW
    }

    private fun entriesOf(vararg symbols: String): List<SymbolEntry> =
        symbols.mapNotNull { bySymbolMap[it] }

    private val englishDirectMap: Map<String, List<SymbolEntry>> = mapOf(
        "alpha" to entriesOf("α", "Α"),
        "beta" to entriesOf("β", "Β"),
        "gamma" to entriesOf("γ", "Γ"),
        "delta" to entriesOf("δ", "Δ"),
        "epsilon" to entriesOf("ε", "Ε"),
        "zeta" to entriesOf("ζ", "Ζ"),
        "eta" to entriesOf("η", "Η"),
        "theta" to entriesOf("θ", "Θ"),
        "iota" to entriesOf("ι", "Ι"),
        "kappa" to entriesOf("κ", "Κ"),
        "lambda" to entriesOf("λ", "Λ"),
        "mu" to entriesOf("μ", "Μ"),
        "nu" to entriesOf("ν", "Ν"),
        "xi" to entriesOf("ξ", "Ξ"),
        "omicron" to entriesOf("ο", "Ο"),
        "pi" to entriesOf("π", "Π"),
        "rho" to entriesOf("ρ", "Ρ"),
        "sigma" to entriesOf("σ", "Σ"),
        "tau" to entriesOf("τ", "Τ"),
        "upsilon" to entriesOf("υ", "Υ"),
        "phi" to entriesOf("φ", "Φ", "Ф"),
        "chi" to entriesOf("χ", "Χ"),
        "psi" to entriesOf("ψ", "Ψ"),
        "omega" to entriesOf("ω", "Ω"),
        "kelvin" to entriesOf("K"),
        "celsius" to entriesOf("℃"),
        "fahrenheit" to entriesOf("℉"),
        "angstrom" to entriesOf("Å"),
        "ohm" to entriesOf("Ω"),
        "euro" to entriesOf("€"),
        "pound" to entriesOf("£"),
        "yen" to entriesOf("¥"),
        "bitcoin" to entriesOf("₿"),
        "infinity" to entriesOf("∞"),
        "nabla" to entriesOf("∇"),
        "partial" to entriesOf("∂"),
        "hbar" to entriesOf("ℏ"),
        "sqrt" to entriesOf("√"),
        "approx" to entriesOf("≈"),
        "triangle" to entriesOf("△", "▲"),
        "star" to entriesOf("☆", "★"),
        "heart" to entriesOf("♡", "♥")
    )

    private val chineseDirectMap: Map<String, List<SymbolEntry>> = mapOf(
        "aerfa" to entriesOf("α", "Α"),
        "beita" to entriesOf("β", "Β"),
        "gama" to entriesOf("γ", "Γ"),
        "deerta" to entriesOf("δ", "Δ"),
        "aipuxilong" to entriesOf("ε", "Ε"),
        "zeita" to entriesOf("ζ", "Ζ"),
        "yita" to entriesOf("η", "Η"),
        "xita" to entriesOf("θ", "Θ"),
        "yaota" to entriesOf("ι", "Ι"),
        "kapa" to entriesOf("κ", "Κ"),
        "lanmuda" to entriesOf("λ", "Λ"),
        "miu" to entriesOf("μ", "Μ"),
        "niu" to entriesOf("ν", "Ν"),
        "kesai" to entriesOf("ξ", "Ξ"),
        "oumikexilong" to entriesOf("ο", "Ο"),
        "pai" to entriesOf("π", "Π"),
        "rou" to entriesOf("ρ", "Ρ"),
        "xigema" to entriesOf("σ", "Σ"),
        "tao" to entriesOf("τ", "Τ"),
        "yupuxilong" to entriesOf("υ", "Υ"),
        "fai" to entriesOf("φ", "Φ", "Ф"),
        "kai" to entriesOf("χ", "Χ"),
        "pusai" to entriesOf("ψ", "Ψ"),
        "oumiga" to entriesOf("ω", "Ω"),
        "kaierwen" to entriesOf("K"),
        "sheshidu" to entriesOf("℃"),
        "huashidu" to entriesOf("℉"),
        "oumu" to entriesOf("Ω"),
        "ouyuan" to entriesOf("€"),
        "yingbang" to entriesOf("£"),
        "riyuan" to entriesOf("¥"),
        "bitebi" to entriesOf("₿"),
        "wuqiong" to entriesOf("∞"),
        "genhao" to entriesOf("√"),
        "jifen" to entriesOf("∫"),
        "qiuhe" to entriesOf("∑"),
        "piandao" to entriesOf("∂"),
        "tidu" to entriesOf("∇"),
        "sanjiao" to entriesOf("△", "▲"),
        "wujiaoxing" to entriesOf("☆", "★"),
        "xingxing" to entriesOf("☆", "★"),
        "aixin" to entriesOf("♡", "♥"),
        "yinfu" to entriesOf("♪", "♫")
    )

    private val SAFE_SHORT_DIRECT_ALIASES: Set<String> = setOf(
        "pm", "eq", "le", "ge", "lt", "gt", "ne",
        "mm", "cm", "km", "kg", "mg", "ml", "um", "m2", "m3", "tm", "sm"
    )

    private val autoAllSymbolsDirectMap: Map<String, List<SymbolEntry>> by lazy {
        val map = LinkedHashMap<String, MutableList<SymbolEntry>>(512)
        for (entry in allSymbols) {
            if (entry.category !in CAT_PUNCT..CAT_ARROW) continue
            for (rawAlias in entry.aliases) {
                val alias = rawAlias.trim().lowercase()
                if (alias.length >= 3 || alias in SAFE_SHORT_DIRECT_ALIASES) {
                    val bucket = map.getOrPut(alias) { ArrayList(2) }
                    if (bucket.none { it.symbol == entry.symbol } && bucket.size < 4) {
                        bucket.add(entry)
                    }
                }
            }
        }
        map
    }

    fun matchDirectSymbols(
        code: String,
        englishMode: Boolean,
        settings: com.padkeyext.data.prefs.PadKeySettings = com.padkeyext.data.prefs.AppPrefs.settings.value
    ): List<SymbolEntry> {
        val clean = code.trim().lowercase()
        if (clean.length < 2) return emptyList()
        val blocked = settings.blockedSuggestSymbols
        val disabledCats = settings.disabledSymbolSuggestCategories
        val customMatches = if (CAT_CUSTOM !in disabledCats) {
            CustomLexiconStore.matchCustomDirectSymbols(clean).filter { it.symbol !in blocked }
        } else {
            emptyList()
        }
        if (customMatches.isNotEmpty()) return customMatches
        if (!settings.enableDirectSymbolSuggest) return emptyList()
        val customVMatches = CustomLexiconStore.matchCustomVGroupDirectSymbols(clean, blocked)
        if (customVMatches.isNotEmpty()) return customVMatches
        val raw = if (englishMode) {
            // English typing keeps the original HEAD behavior: curated English alias map only
            // (`alpha` -> `α`); auto-generated aliases must not leak into English mode.
            englishDirectMap[clean]
        } else {
            // Chinese mode: short unit/measure aliases (`pm`, `cm`, `kg`, ...) must never be offered
            // as direct symbols, otherwise they shadow real pinyin input for the same keys.
            val safeShortAlias = clean in SAFE_SHORT_DIRECT_ALIASES
            val englishAlias = if (safeShortAlias) null else englishDirectMap[clean]
            val chineseAlias = chineseDirectMap[clean]
            val autoAlias = if (safeShortAlias || !isAutoSymbolAliasEligibleInChineseMode(clean)) {
                null
            } else {
                autoAllSymbolsDirectMap[clean] ?: SymbolPackManager.matchExtraDirectSymbols(clean).ifEmpty { null }
            }
            englishAlias ?: chineseAlias ?: autoAlias
        }
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.filter { it.category !in disabledCats && it.symbol !in blocked }
    }

    /**
     * Chinese-mode gate for [autoAllSymbolsDirectMap]: full-pinyin aliases (e.g. `sanjiao` -> `△`)
     * are kept, but aliases that only parse as an initial/prefix shorthand (`sj`-style short codes)
     * are skipped — those must stay in the pinyin candidate stream instead of auto-committing.
     */
    private fun isAutoSymbolAliasEligibleInChineseMode(clean: String): Boolean {
        val seg = PinyinSegmenter.segment(clean)
        if (seg.isEmpty()) return true
        if (PinyinSegmenter.countInvalidFragments(seg) == 0) return true
        val prefixish = PinyinSegmenter.isValidMixedSegmentation(seg) ||
            PinyinSegmenter.isValidPrefix(seg.last())
        return !prefixish
    }

    fun frecencyScore(useCount: Int, lastUsedAt: Long, now: Long): Double {
        if (useCount <= 0) return 0.0
        val ageHours = ((now - lastUsedAt).coerceAtLeast(0L)) / 3_600_000.0
        val recencyMultiplier = 1.0 / (1.0 + ageHours / 72.0)
        val recentBoost = if (ageHours < 1.0) 1.5 else 0.0
        return useCount * recencyMultiplier + recentBoost
    }

    fun getFrequentSymbols(
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        pinnedSymbols: List<String> = com.padkeyext.data.prefs.AppPrefs.settings.value.pinnedSymbols
    ): List<SymbolEntry> {
        val pinnedEntries = pinnedSymbols.map { sym ->
            CustomLexiconStore.lookupCustomEntryBySymbol(sym)
                ?: bySymbolMap[sym]
                ?: SymbolPackManager.lookupExtraSymbol(sym)
                ?: SymbolAssetsIndex.lookupBySymbol(sym)
                ?: SymbolEntry(sym, "置顶", CAT_FREQUENT, emptyList())
        }
        val pinnedSet = pinnedSymbols.toHashSet()
        val usedEntries = usageMap.values
            .filter { it.useCount > 0 && it.symbol !in pinnedSet }
            .sortedByDescending { frecencyScore(it.useCount, it.lastUsedAt, now) }
            .map { usage ->
                CustomLexiconStore.lookupCustomEntryBySymbol(usage.symbol)
                    ?: bySymbolMap[usage.symbol]
                    ?: SymbolPackManager.lookupExtraSymbol(usage.symbol)
                    ?: SymbolAssetsIndex.lookupBySymbol(usage.symbol)
                    ?: SymbolEntry(usage.symbol, "常用·${usage.useCount}次", CAT_FREQUENT, emptyList())
            }
            .take(24)

        val base = (pinnedEntries + usedEntries)
        if (base.size >= 18) return base.take(36).map { it.withPinyin() }

        val existing = base.mapTo(HashSet()) { it.symbol }
        val starters = starterFrequentSymbols
            .mapNotNull { bySymbolMap[it] }
            .filter { it.symbol !in existing }
        return (base + starters).take(36).map { it.withPinyin() }
    }

    private fun SymbolEntry.withPinyin(): SymbolEntry {
        if (pinyin.isNotEmpty() || category != CAT_RADICAL) return this
        val py = RadicalDictIndex.lookupPinyin(symbol)
        return if (py.isNotEmpty()) copy(pinyin = py) else this
    }

    fun searchCuratedSymbols(
        query: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        limit: Int = 24
    ): List<SymbolEntry> {
        val extraSyms = SymbolPackManager.extraSymbols.value
        val pool = CustomLexiconStore.mergeCuratedSymbols(if (extraSyms.isEmpty()) vSymbolPool else vSymbolPool + extraSyms)
        val trimmed = query.trim().lowercase()
        val noSpaces = trimmed.replace(" ", "")
        if (trimmed.isEmpty()) {
            val priority = listOf("△", "☆", "★", "♡", "δ", "Δ", "τ", "ρ", "χ", "η", "ζ", "Φ", "Ф", "€", "K", "℃", "Ω", "∞", "√", "∫", "→")
            val priSet = priority.toHashSet()
            val starter = priority.mapNotNull { bySymbolMap[it] }
            val used = pool.filter { (usageMap[it.symbol]?.useCount ?: 0) > 0 }
                .sortedByDescending {
                    val u = usageMap[it.symbol]!!
                    frecencyScore(u.useCount, u.lastUsedAt, now)
                }
            val merged = (used + starter + pool.filter { it.symbol !in priSet }).distinctBy { it.symbol }
            return merged.take(limit)
        }

        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return pool.mapNotNull { entry ->
            val matchScore = scoreCuratedEntry(entry, trimmed, noSpaces, tokens)
            if (matchScore <= 0.0) return@mapNotNull null
            val u = usageMap[entry.symbol]
            val frecency = if (u != null) frecencyScore(u.useCount, u.lastUsedAt, now) else 0.0
            entry to (matchScore + frecency * 35.0)
        }.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private fun scoreCuratedEntry(
        entry: SymbolEntry,
        rawLower: String,
        noSpaces: String,
        tokens: List<String>
    ): Double {
        val primary = entry.aliases.getOrNull(0)
        val secondary = entry.aliases.getOrNull(1)
        if (entry.symbol.equals(rawLower, ignoreCase = true) ||
            entry.name.equals(rawLower, ignoreCase = true) ||
            (primary != null && primary.equals(noSpaces, ignoreCase = true)) ||
            (secondary != null && secondary.equals(noSpaces, ignoreCase = true))
        ) {
            return 1100.0
        }
        if (entry.aliases.any { it.equals(noSpaces, ignoreCase = true) }) {
            return 1000.0
        }
        if (entry.name.lowercase().startsWith(rawLower) ||
            (primary != null && primary.startsWith(noSpaces, ignoreCase = true)) ||
            (secondary != null && secondary.startsWith(noSpaces, ignoreCase = true))
        ) {
            return 650.0
        }
        if (entry.aliases.any { it.startsWith(noSpaces, ignoreCase = true) }) {
            return 600.0
        }
        if (tokens.size >= 2 && tokens.all { t -> entry.aliases.any { it.contains(t) } || entry.name.contains(t, true) }) {
            return 400.0
        }
        if (entry.name.contains(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.contains(noSpaces, ignoreCase = true) }
        ) {
            return 250.0
        }
        return 0.0
    }

    private fun prioritizePinned(items: List<SymbolEntry>, pinnedSymbols: List<String>): List<SymbolEntry> {
        if (pinnedSymbols.isEmpty() || items.isEmpty()) return items
        val pinOrder = HashMap<String, Int>(pinnedSymbols.size)
        pinnedSymbols.forEachIndexed { idx, s -> pinOrder[s] = idx }
        val pinned = ArrayList<SymbolEntry>()
        val rest = ArrayList<SymbolEntry>(items.size)
        for (it in items) {
            if (it.symbol in pinOrder) pinned.add(it) else rest.add(it)
        }
        if (pinned.isEmpty()) return items
        pinned.sortBy { pinOrder[it.symbol] ?: Int.MAX_VALUE }
        return pinned + rest
    }

    fun searchByGroupKey(
        query: String,
        activeGroupKey: String,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        pinnedSymbols: List<String> = com.padkeyext.data.prefs.AppPrefs.settings.value.pinnedSymbols
    ): List<SymbolEntry> {
        if (query.trim().isNotEmpty()) {
            return search(query, CAT_FREQUENT, usageMap, now, pinnedSymbols)
        }
        val customPrefix = SymbolGroupKey.customPrefixOf(activeGroupKey)
        if (customPrefix != null) {
            return prioritizePinned(CustomLexiconStore.buildCustomGroupPanelEntries(customPrefix), pinnedSymbols)
        }
        val builtInId = SymbolGroupKey.builtInIdOf(activeGroupKey) ?: CAT_FREQUENT
        return search("", builtInId, usageMap, now, pinnedSymbols)
    }

    fun search(
        query: String,
        activeTabIndex: Int,
        usageMap: Map<String, SymbolUsageEntity>,
        now: Long = System.currentTimeMillis(),
        pinnedSymbols: List<String> = com.padkeyext.data.prefs.AppPrefs.settings.value.pinnedSymbols
    ): List<SymbolEntry> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) {
            val base = when (activeTabIndex) {
                CAT_FREQUENT -> return getFrequentSymbols(usageMap, now, pinnedSymbols)
                CAT_EMOJI -> CustomLexiconStore.mergeEmojiEntries(SymbolAssetsIndex.emojiEntries)
                CAT_KAOMOJI -> CustomLexiconStore.mergeKaomojiEntries(SymbolAssetsIndex.kaomojiEntries)
                CAT_MATH -> CustomLexiconStore.mergeCuratedSymbols(
                    allSymbols.filter { it.category == activeTabIndex } + SymbolPackManager.extraSymbolsForCategory(activeTabIndex)
                ).map { it.withPinyin() }
                CAT_CUSTOM -> CustomLexiconStore.buildCustomPanelEntries()
                else -> {
                    val hidden = CustomLexiconStore.hiddenSymbols.value
                    val customMap = CustomLexiconStore.customSymbols.value.associateBy { it.symbol }
                    (allSymbols.filter { it.category == activeTabIndex } + SymbolPackManager.extraSymbolsForCategory(activeTabIndex))
                        .filter { it.symbol !in hidden }
                        .map { entry ->
                            val ov = customMap[entry.symbol]
                            if (ov != null) entry.copy(name = ov.name, aliases = ov.triggers, subGroup = ov.subGroup) else entry
                        }
                        .map { it.withPinyin() }
                }
            }
            return prioritizePinned(base, pinnedSymbols)
        }

        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val noSpaces = trimmed.replace(" ", "")

        val extraSyms = SymbolPackManager.extraSymbols.value
        val searchableCurated = CustomLexiconStore.buildCustomPanelEntries() +
            CustomLexiconStore.mergeCuratedSymbols(if (extraSyms.isEmpty()) allSymbols else allSymbols + extraSyms)
        val curatedMatches = searchableCurated.mapNotNull { entry ->
            val matchScore = computeMatchScore(entry, trimmed, noSpaces, tokens)
            if (matchScore <= 0.0) return@mapNotNull null

            val usage = usageMap[entry.symbol]
            val frecency = if (usage != null) frecencyScore(usage.useCount, usage.lastUsedAt, now) else 0.0
            entry.withPinyin() to (matchScore + frecency * 40.0)
        }.sortedByDescending { it.second }.map { it.first }

        val assetPool = CustomLexiconStore.mergeEmojiEntries(SymbolAssetsIndex.emojiEntries) +
            CustomLexiconStore.mergeKaomojiEntries(SymbolAssetsIndex.kaomojiEntries)
        val assetMatches = SymbolAssetsIndex.searchEntries(assetPool, trimmed, usageMap, now, limit = 36)
        val dictMatches = RadicalDictIndex.search(trimmed, usageMap, now, maxResults = 36)

        val seen = HashSet<String>(curatedMatches.size + assetMatches.size + dictMatches.size)
        val merged = ArrayList<SymbolEntry>(72)
        for (entry in curatedMatches) {
            if (seen.add(entry.symbol)) merged.add(entry)
            if (merged.size >= 72) break
        }
        if (merged.size < 72) {
            for (entry in assetMatches) {
                if (seen.add(entry.symbol)) merged.add(entry)
                if (merged.size >= 72) break
            }
        }
        if (merged.size < 72) {
            for (entry in dictMatches) {
                if (seen.add(entry.symbol)) merged.add(entry)
                if (merged.size >= 72) break
            }
        }
        return merged
    }

    private fun computeMatchScore(
        entry: SymbolEntry,
        rawLower: String,
        noSpaces: String,
        tokens: List<String>
    ): Double {
        if (entry.symbol.equals(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.equals(noSpaces, ignoreCase = true) }
        ) {
            return 1000.0
        }

        val joinedRadicals = entry.radicals.joinToString("")
        if (joinedRadicals.isNotEmpty()) {
            if (joinedRadicals == noSpaces) return 900.0
            if (joinedRadicals.startsWith(noSpaces)) return 800.0
        }

        if (tokens.size >= 2 && entry.radicals.isNotEmpty()) {
            val allTokensMatch = tokens.all { token ->
                entry.radicals.any { rad -> rad.startsWith(token) }
            }
            if (allTokensMatch) return 750.0
        }

        if (entry.aliases.any { it.startsWith(noSpaces, ignoreCase = true) } ||
            entry.name.lowercase().startsWith(rawLower)
        ) {
            return 550.0
        }

        if (entry.radicals.any { it.startsWith(noSpaces) }) {
            return 450.0
        }

        if (entry.name.contains(rawLower, ignoreCase = true) ||
            entry.aliases.any { it.contains(noSpaces, ignoreCase = true) } ||
            entry.subGroup.contains(rawLower, ignoreCase = true) ||
            joinedRadicals.contains(noSpaces)
        ) {
            return 220.0
        }

        return 0.0
    }
}