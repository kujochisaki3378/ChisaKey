#!/usr/bin/env python3
"""
Generates curated, deduplicated on-demand Emoji & Symbol extension packs under packs/symbols/.
Data license: MIT / Unicode CLDR permissive (zero GPLv3).

Packs produced:
  1. packs/symbols/emoji_flags.tsv   (~265 world country/region & special flags with Chinese names + pinyin)
  2. packs/symbols/emoji_modern.tsv  (Unicode 16.0 + 17.0 new emojis + everyday multi-skin-tone gestures)
  3. packs/symbols/kaomoji_ext.tsv   (~115 fresh modern kaomoji across 9 sub-groups)
  4. packs/symbols/symbols_pro.tsv   (~210 pro math/logic/arrows/typography/poker/chess/zodiac symbols)
"""

from pathlib import Path
import gzip
import re

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "packs" / "symbols"
ASSETS_DIR = ROOT / "app" / "src" / "main" / "assets"
SYM_REPO_KT = ROOT / "app" / "src" / "main" / "java" / "com" / "padkeyext" / "data" / "symbol" / "SymbolRepository.kt"


def iso_to_flag(code: str) -> str:
    c = code.upper()
    assert len(c) == 2 and c.isalpha()
    return chr(0x1F1E6 + ord(c[0]) - ord("A")) + chr(0x1F1E6 + ord(c[1]) - ord("A"))


def load_existing_assets():
    with gzip.open(ASSETS_DIR / "emoji_dict.bin", "rt", encoding="utf-8") as f:
        emojis = {l.split("\t")[0] for l in f if l.strip()}
    with gzip.open(ASSETS_DIR / "kaomoji_dict.bin", "rt", encoding="utf-8") as f:
        kaomojis = {l.split("\t")[0] for l in f if l.strip()}
    repo_text = SYM_REPO_KT.read_text(encoding="utf-8")
    repo_syms = set(re.findall(r'SymbolEntry\("([^"]+)"', repo_text))
    return emojis, kaomojis, repo_syms


# Complete ISO 3166-1 alpha-2 world countries & territories: (ISO, Chinese name, pinyin, initials, english)
ISO_FLAGS = [
    ("CN", "中国", "zhongguo", "zg", "china"),
    ("HK", "中国香港", "xianggang", "xg", "hongkong"),
    ("MO", "中国澳门", "aomen", "am", "macau"),
    ("TW", "中国台湾", "taiwan", "tw", "taiwan"),
    ("JP", "日本", "riben", "rb", "japan"),
    ("KR", "韩国", "hanguo", "hg", "korea"),
    ("KP", "朝鲜", "chaoxian", "cx", "northkorea"),
    ("US", "美国", "meiguo", "mg", "usa"),
    ("GB", "英国", "yingguo", "yg", "uk"),
    ("FR", "法国", "faguo", "fg", "france"),
    ("DE", "德国", "deguo", "dg", "germany"),
    ("IT", "意大利", "yidali", "ydl", "italy"),
    ("ES", "西班牙", "xibanya", "xby", "spain"),
    ("PT", "葡萄牙", "putaoya", "pty", "portugal"),
    ("RU", "俄罗斯", "eluosi", "els", "russia"),
    ("CA", "加拿大", "jianada", "jnd", "canada"),
    ("AU", "澳大利亚", "aodaliya", "adly", "australia"),
    ("NZ", "新西兰", "xinxilan", "xxl", "newzealand"),
    ("SG", "新加坡", "xinjiapo", "xjp", "singapore"),
    ("MY", "马来西亚", "malaixiya", "mlxy", "malaysia"),
    ("TH", "泰国", "taiguo", "tg", "thailand"),
    ("VN", "越南", "yuenan", "yn", "vietnam"),
    ("ID", "印度尼西亚", "yindunixiya", "ydnxy", "indonesia"),
    ("PH", "菲律宾", "feilvbin", "flb", "philippines"),
    ("IN", "印度", "yindu", "yd", "india"),
    ("PK", "巴基斯坦", "bajisitan", "bjst", "pakistan"),
    ("BD", "孟加拉国", "mengjialaguo", "mjlg", "bangladesh"),
    ("LK", "斯里兰卡", "sililanka", "sllk", "srilanka"),
    ("NP", "尼泊尔", "niboer", "nbe", "nepal"),
    ("BT", "不丹", "budan", "bd", "bhutan"),
    ("MV", "马尔代夫", "maerdaifu", "medf", "maldives"),
    ("MM", "缅甸", "miandian", "md", "myanmar"),
    ("KH", "柬埔寨", "jianpuzhai", "jpz", "cambodia"),
    ("LA", "老挝", "laowo", "lw", "laos"),
    ("BN", "文莱", "wenlai", "wl", "brunei"),
    ("TL", "东帝汶", "dongdiwen", "ddw", "timorleste"),
    ("MN", "蒙古", "menggu", "mg", "mongolia"),
    ("KZ", "哈萨克斯坦", "hasakesitan", "hskst", "kazakhstan"),
    ("UZ", "乌兹别克斯坦", "wuzibiekesitan", "wzbkst", "uzbekistan"),
    ("KG", "吉尔吉斯斯坦", "jierjisisitan", "jejss", "kyrgyzstan"),
    ("TJ", "塔吉克斯坦", "tajikesitan", "tjkst", "tajikistan"),
    ("TM", "土库曼斯坦", "tukumansitan", "tkmst", "turkmenistan"),
    ("AF", "阿富汗", "afuhan", "afh", "afghanistan"),
    ("IR", "伊朗", "yilang", "yl", "iran"),
    ("IQ", "伊拉克", "yilake", "ylk", "iraq"),
    ("SA", "沙特阿拉伯", "shatealabo", "stalb", "saudi"),
    ("AE", "阿联酋", "alianqiu", "alq", "uae"),
    ("QA", "卡塔尔", "kataer", "kte", "qatar"),
    ("KW", "科威特", "keweite", "kwt", "kuwait"),
    ("BH", "巴林", "balin", "bl", "bahrain"),
    ("OM", "阿曼", "aman", "am", "oman"),
    ("YE", "也门", "yemen", "ym", "yemen"),
    ("JO", "约旦", "yuedan", "yd", "jordan"),
    ("LB", "黎巴嫩", "libanen", "lbn", "lebanon"),
    ("SY", "叙利亚", "xuliya", "xly", "syria"),
    ("IL", "以色列", "yiselie", "ysl", "israel"),
    ("PS", "巴勒斯坦", "balesitan", "blst", "palestine"),
    ("TR", "土耳其", "tuerqi", "teq", "turkey"),
    ("CY", "塞浦路斯", "saipulusi", "spls", "cyprus"),
    ("GE", "格鲁吉亚", "gelujiya", "gljy", "georgia"),
    ("AM", "亚美尼亚", "yameiniya", "ymny", "armenia"),
    ("AZ", "阿塞拜疆", "asaibaijiang", "asbj", "azerbaijan"),
    ("CH", "瑞士", "ruishi", "rs", "switzerland"),
    ("AT", "奥地利", "aodili", "adl", "austria"),
    ("NL", "荷兰", "helan", "hl", "netherlands"),
    ("BE", "比利时", "bilishi", "bls", "belgium"),
    ("LU", "卢森堡", "lusenbao", "lsb", "luxembourg"),
    ("IE", "爱尔兰", "aierlan", "ael", "ireland"),
    ("SE", "瑞典", "ruidian", "rd", "sweden"),
    ("NO", "挪威", "nuowei", "nw", "norway"),
    ("DK", "丹麦", "danmai", "dm", "denmark"),
    ("FI", "芬兰", "fenlan", "fl", "finland"),
    ("IS", "冰岛", "bingdao", "bd", "iceland"),
    ("PL", "波兰", "bolan", "bl", "poland"),
    ("CZ", "捷克", "jieke", "jk", "czech"),
    ("SK", "斯洛伐克", "siluofake", "slfk", "slovakia"),
    ("HU", "匈牙利", "xiongyali", "xyl", "hungary"),
    ("RO", "罗马尼亚", "luomaniya", "lmny", "romania"),
    ("BG", "保加利亚", "baojialiya", "bjly", "bulgaria"),
    ("GR", "希腊", "xila", "xl", "greece"),
    ("UA", "乌克兰", "wukelan", "wkl", "ukraine"),
    ("BY", "白俄罗斯", "baieluosi", "bels", "belarus"),
    ("MD", "摩尔多瓦", "moerduowa", "medw", "moldova"),
    ("EE", "爱沙尼亚", "aishaniya", "asny", "estonia"),
    ("LV", "拉脱维亚", "latuoweiya", "ltwy", "latvia"),
    ("LT", "立陶宛", "litaowan", "ltw", "lithuania"),
    ("HR", "克罗地亚", "keluodiya", "kldy", "croatia"),
    ("SI", "斯洛文尼亚", "siluowenniya", "slwny", "slovenia"),
    ("RS", "塞尔维亚", "saierweiya", "sewy", "serbia"),
    ("BA", "波黑", "bohei", "bh", "bosnia"),
    ("ME", "黑山", "heishan", "hs", "montenegro"),
    ("MK", "北马其顿", "beimaqidun", "bmqd", "northmacedonia"),
    ("AL", "阿尔巴尼亚", "aerbaniya", "aebny", "albania"),
    ("XK", "科索沃", "kesuowo", "ksw", "kosovo"),
    ("MT", "马耳他", "maerta", "met", "malta"),
    ("MC", "摩纳哥", "monage", "mng", "monaco"),
    ("AD", "安道尔", "andaoer", "ade", "andorra"),
    ("SM", "圣马力诺", "shengmalinuo", "smln", "sanmarino"),
    ("VA", "梵蒂冈", "fandigang", "fdg", "vatican"),
    ("LI", "列支敦士登", "liezhidunshideng", "lzdsd", "liechtenstein"),
    ("GI", "直布罗陀", "zhibuluotuo", "zblt", "gibraltar"),
    ("FO", "法罗群岛", "faluoqundao", "flqd", "faroe"),
    ("GL", "格陵兰", "gelinglan", "gll", "greenland"),
    ("AX", "奥兰群岛", "aolanqundao", "alqd", "aland"),
    ("GG", "根西岛", "genxidao", "gxd", "guernsey"),
    ("JE", "泽西岛", "zexidao", "zxd", "jersey"),
    ("IM", "马恩岛", "maendao", "med", "isleofman"),
    ("CQ", "萨克岛", "sakedao", "skd", "sark"),
    ("SJ", "斯瓦尔巴", "siwaerba", "sweb", "svalbard"),
    ("EU", "欧盟", "oumeng", "om", "eu"),
    ("UN", "联合国", "lianheguo", "lhg", "un"),
    ("MX", "墨西哥", "moxige", "mxg", "mexico"),
    ("BR", "巴西", "baxi", "bx", "brazil"),
    ("AR", "阿根廷", "agenting", "agt", "argentina"),
    ("CL", "智利", "zhili", "zl", "chile"),
    ("CO", "哥伦比亚", "gelunbiya", "glby", "colombia"),
    ("PE", "秘鲁", "bilu", "bl", "peru"),
    ("VE", "委内瑞拉", "weineiruila", "wnrl", "venezuela"),
    ("EC", "厄瓜多尔", "eguaduoer", "egde", "ecuador"),
    ("BO", "玻利维亚", "boliweiya", "blwy", "bolivia"),
    ("PY", "巴拉圭", "balagui", "blg", "paraguay"),
    ("UY", "乌拉圭", "wulagui", "wlg", "uruguay"),
    ("GY", "圭亚那", "guiyana", "gyn", "guyana"),
    ("SR", "苏里南", "sulinan", "sln", "suriname"),
    ("GF", "法属圭亚那", "fashuguiyana", "fsgyn", "frenchguiana"),
    ("FK", "福克兰群岛", "fukelanqundao", "fklqd", "falkland"),
    ("CU", "古巴", "guba", "gb", "cuba"),
    ("JM", "牙买加", "yamaijia", "ymj", "jamaica"),
    ("HT", "海地", "haidi", "hd", "haiti"),
    ("DO", "多米尼加", "duominijia", "dmnj", "dominican"),
    ("PR", "波多黎各", "boduolige", "bdlg", "puertorico"),
    ("BS", "巴哈马", "bahama", "bhm", "bahamas"),
    ("BB", "巴巴多斯", "babaduosi", "bbds", "barbados"),
    ("TT", "特立尼达和多巴哥", "telinida", "tlnd", "trinidad"),
    ("GT", "危地马拉", "weidimala", "wdml", "guatemala"),
    ("BZ", "伯利兹", "bolizi", "blz", "belize"),
    ("HN", "洪都拉斯", "hongdulasi", "hdls", "honduras"),
    ("SV", "萨尔瓦多", "saerwaduo", "sewd", "elsalvador"),
    ("NI", "尼加拉瓜", "nijialagua", "njlg", "nicaragua"),
    ("CR", "哥斯达黎加", "gesidalijia", "gsdlj", "costarica"),
    ("PA", "巴拿马", "banama", "bnm", "panama"),
    ("AG", "安提瓜和巴布达", "antigua", "atg", "antigua"),
    ("DM", "多米尼克", "duominike", "dmnk", "dominica"),
    ("GD", "格林纳达", "gelinnada", "glnd", "grenada"),
    ("KN", "圣基茨和尼维斯", "shengjici", "sjc", "saintkitts"),
    ("LC", "圣卢西亚", "shengluxiya", "slxy", "saintlucia"),
    ("VC", "圣文森特", "shengwensente", "swst", "saintvincent"),
    ("AW", "阿鲁巴", "aluba", "alb", "aruba"),
    ("CW", "库拉索", "kulasuo", "kls", "curacao"),
    ("BM", "百慕大", "baimuda", "bmd", "bermuda"),
    ("KY", "开曼群岛", "kaimanqundao", "kmqd", "cayman"),
    ("VG", "英属维尔京群岛", "weierjing", "wej", "bvi"),
    ("VI", "美属维尔京群岛", "meishuweierjing", "mswej", "usvi"),
    ("TC", "特克斯和凯科斯", "tekesi", "tks", "turks"),
    ("AI", "安圭拉", "anguila", "agl", "anguilla"),
    ("MS", "蒙特塞拉特", "mengtesailate", "mtslt", "montserrat"),
    ("GP", "瓜德罗普", "guadeluopu", "gdlp", "guadeloupe"),
    ("MQ", "马提尼克", "matinike", "mtnk", "martinique"),
    ("SX", "荷属圣马丁", "shengmading", "smd", "sintmaarten"),
    ("MF", "法属圣马丁", "fashushengmading", "fssmd", "saintmartin"),
    ("BL", "圣巴泰勒米", "shengbatailemi", "sbtlm", "saintbarthelemy"),
    ("PM", "圣皮埃尔和密克隆", "shengpiaier", "spae", "saintpierre"),
    ("BQ", "荷属加勒比", "heshujialebi", "hsjlb", "caribbean"),
    ("EG", "埃及", "aiji", "aj", "egypt"),
    ("ZA", "南非", "nanfei", "nf", "southafrica"),
    ("NG", "尼日利亚", "niriliya", "nrly", "nigeria"),
    ("KE", "肯尼亚", "kenniya", "kny", "kenya"),
    ("ET", "埃塞俄比亚", "aisaiebiya", "aseby", "ethiopia"),
    ("MA", "摩洛哥", "moluoge", "mlg", "morocco"),
    ("DZ", "阿尔及利亚", "aerjiliya", "aejly", "algeria"),
    ("TN", "突尼斯", "tunisi", "tns", "tunisia"),
    ("LY", "利比亚", "libiya", "lby", "libya"),
    ("SD", "苏丹", "sudan", "sd", "sudan"),
    ("SS", "南苏丹", "nansudan", "nsd", "southsudan"),
    ("GH", "加纳", "jiana", "jn", "ghana"),
    ("TZ", "坦桑尼亚", "tansangniya", "tsny", "tanzania"),
    ("UG", "乌干达", "wuganda", "wgd", "uganda"),
    ("RW", "卢旺达", "luwangda", "lwd", "rwanda"),
    ("BI", "布隆迪", "bulongdi", "bld", "burundi"),
    ("CM", "喀麦隆", "kamailong", "kml", "cameroon"),
    ("CI", "科特迪瓦", "ketediwa", "ktdw", "cotedivoire"),
    ("SN", "塞内加尔", "saineijiaer", "snje", "senegal"),
    ("ML", "马里", "mali", "ml", "mali"),
    ("BF", "布基纳法索", "bujinafasuo", "bjnfs", "burkinafaso"),
    ("NE", "尼日尔", "nirier", "nre", "niger"),
    ("TD", "乍得", "zhade", "zd", "chad"),
    ("MR", "毛里塔尼亚", "maolitaniya", "mltny", "mauritania"),
    ("GM", "冈比亚", "gangbiya", "gby", "gambia"),
    ("GN", "几内亚", "jineiya", "jny", "guinea"),
    ("GW", "几内亚比绍", "jineiyabishao", "jnybs", "guineabissau"),
    ("SL", "塞拉利昂", "sailaliang", "slla", "sierraleone"),
    ("LR", "利比里亚", "libiliya", "lbly", "liberia"),
    ("TG", "多哥", "duoge", "dg", "togo"),
    ("BJ", "贝宁", "beining", "bn", "benin"),
    ("CV", "佛得角", "fodejiao", "fdj", "caboverde"),
    ("AO", "安哥拉", "angela", "agl", "angola"),
    ("MZ", "莫桑比克", "mosangbike", "msbk", "mozambique"),
    ("ZM", "赞比亚", "zanbiya", "zby", "zambia"),
    ("ZW", "津巴布韦", "jinbabuwei", "jbbw", "zimbabwe"),
    ("BW", "博茨瓦纳", "bociwana", "bcwn", "botswana"),
    ("NA", "纳米比亚", "namibiya", "nmby", "namibia"),
    ("MW", "马拉维", "malawei", "mlw", "malawi"),
    ("LS", "莱索托", "laisuotuo", "lst", "lesotho"),
    ("SZ", "斯威士兰", "siweishilan", "swsl", "eswatini"),
    ("MG", "马达加斯加", "madajiasijia", "mdjsj", "madagascar"),
    ("MU", "毛里求斯", "maoliqiusi", "mlqs", "mauritius"),
    ("SC", "塞舌尔", "saisheer", "sse", "seychelles"),
    ("KM", "科摩罗", "kemoluo", "kml", "comoros"),
    ("RE", "留尼汪", "liuniwang", "lnw", "reunion"),
    ("YT", "马约特", "mayuete", "myt", "mayotte"),
    ("CD", "刚果(金)", "gangguojin", "ggj", "drc"),
    ("CG", "刚果(布)", "gangguobu", "ggb", "congo"),
    ("GA", "加蓬", "jiapeng", "jp", "gabon"),
    ("GQ", "赤道几内亚", "chidaojineiya", "cdjny", "equatorialguinea"),
    ("CF", "中非", "zhongfei", "zf", "car"),
    ("ST", "圣多美和普林西比", "shengduomei", "sdm", "saotome"),
    ("SO", "索马里", "suomali", "sml", "somalia"),
    ("DJ", "吉布提", "jibuti", "jbt", "djibouti"),
    ("ER", "厄立特里亚", "eliteliya", "eltly", "eritrea"),
    ("EH", "西撒哈拉", "xisahala", "xshl", "westernsahara"),
    ("SH", "圣赫勒拿", "shenghelena", "shln", "sainthelena"),
    ("FJ", "斐济", "feiji", "fj", "fiji"),
    ("PG", "巴布亚新几内亚", "babuyaxinjineiya", "bbyxjny", "papua"),
    ("SB", "所罗门群岛", "suoluomenqundao", "slmqd", "solomon"),
    ("VU", "瓦努阿图", "wanuatu", "wnat", "vanuatu"),
    ("WS", "萨摩亚", "samoya", "smy", "samoa"),
    ("TO", "汤加", "tangjia", "tj", "tonga"),
    ("KI", "基里巴斯", "jilibasi", "jlbs", "kiribati"),
    ("FM", "密克罗尼西亚", "mikeluonixiya", "mklnxy", "micronesia"),
    ("MH", "马绍尔群岛", "mashaoerqundao", "mseqd", "marshall"),
    ("PW", "帕劳", "palao", "pl", "palau"),
    ("NR", "瑙鲁", "naolu", "nl", "nauru"),
    ("TV", "图瓦卢", "tuwalu", "twl", "tuvalu"),
    ("CK", "库克群岛", "kukequndao", "kkqd", "cookislands"),
    ("NU", "纽埃", "niuai", "na", "niue"),
    ("NC", "新喀里多尼亚", "xinkaliduoniya", "xkldny", "newcaledonia"),
    ("PF", "法属波利尼西亚", "bolinixiya", "blnxy", "frenchpolynesia"),
    ("GU", "关岛", "guandao", "gd", "guam"),
    ("MP", "北马里亚纳", "beimaliyana", "bmlyn", "mariana"),
    ("AS", "美属萨摩亚", "meishusamoya", "mssmy", "americansamoa"),
    ("WF", "瓦利斯和富图纳", "walisi", "wls", "wallis"),
    ("TK", "托克劳", "tuokelao", "tkl", "tokelau"),
    ("NF", "诺福克岛", "nuofukedao", "nfkd", "norfolk"),
    ("CX", "圣诞岛", "shengdandao", "sdd", "christmasisland"),
    ("CC", "科科斯群岛", "kekesiqundao", "kksqd", "cocos"),
    ("PN", "皮特凯恩群岛", "pitekaien", "ptke", "pitcairn"),
    ("AQ", "南极洲", "nanjizhou", "njz", "antarctica"),
    ("IC", "加那利群岛", "jianaliqundao", "jnlqd", "canary"),
    ("EA", "休达和梅利利亚", "xiuda", "xd", "ceuta"),
    ("CP", "克利珀顿岛", "kelipodun", "klpd", "clipperton"),
    ("DG", "迪戈加西亚", "digejiaxiya", "dgjxy", "diegogarcia"),
    ("AC", "阿森松岛", "asensongdao", "assd", "ascension"),
    ("TA", "特里斯坦达库尼亚", "telisitan", "tlst", "tristan"),
    ("IO", "英属印度洋领地", "yinduyang", "ydy", "biot"),
    ("GS", "南乔治亚", "nanqiaozhiya", "nqzy", "southgeorgia"),
    ("TF", "法属南部领地", "fashunanbu", "fsnb", "taaf"),
    ("BV", "布韦岛", "buweidao", "bwd", "bouvet"),
    ("HM", "赫德岛", "hededao", "hdd", "heard"),
    ("UM", "美国本土外小岛屿", "meiguoxiaodaoyu", "mgxdy", "usminor"),
]

SPECIAL_FLAGS = [
    ("🏴\U000e0067\U000e0062\U000e0065\U000e006e\U000e0067\U000e007f", "英格兰旗", "yinggelan,ygl,yinggelanqi,england,flag"),
    ("🏴\U000e0067\U000e0062\U000e0073\U000e0063\U000e0074\U000e007f", "苏格兰旗", "sugelan,sgl,sugelanqi,scotland,flag"),
    ("🏴\U000e0067\U000e0062\U000e0077\U000e006c\U000e0073\U000e007f", "威尔士旗", "weiershi,wes,weiershiqi,wales,flag"),
    ("🏳️\u200d🌈", "彩虹旗", "caihongqi,chq,pride,rainbow,flag"),
    ("🏳️\u200d⚧️", "跨性别旗", "kuaxingbieqi,kxbq,trans,flag"),
    ("🏴\u200d☠️", "海盗旗", "haidaoqi,hdq,pirate,flag"),
    ("🏁", "赛车格子旗", "geziqi,saicheqi,gzq,checkered,flag"),
    ("🚩", "三角红旗", "hongqi,sanjiaoqi,hq,redflag,flag"),
    ("🎌", "交叉旗", "jiaochaqi,jcq,crossedflags,flag"),
    ("🏳️", "白旗", "baiqi,bq,touxiang,whiteflag,flag"),
    ("🏴", "黑旗", "heiqi,hq,blackflag,flag"),
]


def build_flags_pack():
    rows = []
    seen = set()
    for iso, cn, py, init, en in ISO_FLAGS:
        sym = iso_to_flag(iso)
        if sym in seen:
            continue
        seen.add(sym)
        aliases = [
            f"{py}guoqi", py, f"{init}gq", init, "guoqi", "flag", iso.lower(), en
        ]
        # dedup preserving order
        uniq = []
        for a in aliases:
            if a and a not in uniq:
                uniq.append(a)
        rows.append(f"{sym}\t{cn}国旗\t{','.join(uniq)}\tflags")
    for sym, name, aliases in SPECIAL_FLAGS:
        if sym not in seen:
            seen.add(sym)
            rows.append(f"{sym}\t{name}\t{aliases}\tflags")
    return rows


def build_modern_emoji_pack(existing_emojis):
    # 1. Unicode 16.0 & 17.0 brand-new emojis
    u16_u17 = [
        ("\U0001fae9", "眼袋疲惫脸", "yandai,pibei,aoye,heiyanquan,tired,exhausted,bags", "smileys"),
        ("\U0001fac6", "指纹", "zhiwen,zw,fingerprint,jiesuo", "people"),
        ("\U0001fabe", "枯树", "kushu,ks,guangtu,leafless,tree", "animals"),
        ("\U0001fadc", "根茎蔬菜", "luobo,genjing,shucai,turnip,beet,root", "food"),
        ("\U0001fa89", "竖琴", "shuqin,sq,harp,yueqi", "objects"),
        ("\U0001fa8f", "铲子", "chanzi,cz,wa,shovel,spade", "objects"),
        ("\U0001fadf", "颜料飞溅", "yanliao,feijian,poqi,splatter,paint", "activities"),
        ("\U0001faea", "变形脸", "bianxinglian,bxl,waiqu,distorted,face", "smileys"),
        ("\U0001faef", "扭打烟云", "niuda,dajia,yanyun,fight,cloud", "smileys"),
        ("\U0001facd", "虎鲸", "hujing,hj,sharenjing,orca,whale", "animals"),
        ("\U0001fac8", "大脚怪", "dajiaoguai,djg,maoguai,bigfoot,hairy", "people"),
        ("\U0001fa8a", "长号", "changhao,ch,trombone,yueqi", "objects"),
        ("\U0001fa8e", "宝箱", "baoxiang,bx,caibao,treasure,chest", "objects"),
        ("\U0001f6d8", "山体滑坡", "huapo,hp,nishiliu,landslide", "travel"),
    ]
    # 2. Everyday multi-skin-tone gestures (Light / Medium-Light / Medium / Medium-Dark / Dark)
    tones = [
        ("\U0001f3fb", "浅肤色", "qianfu"),
        ("\U0001f3fc", "中浅肤色", "zhongqianfu"),
        ("\U0001f3fd", "自然肤色", "ziranfu"),
        ("\U0001f3fe", "小麦肤色", "xiaomaifu"),
        ("\U0001f3ff", "深肤色", "shenfu"),
    ]
    gesture_bases = [
        ("👍", "点赞", "dianzan,zan,bang,thumbsup"),
        ("👎", "踩", "cai,dianchai,thumbsdown"),
        ("👌", "OK手势", "ok,haode,meiwenti"),
        ("✌", "剪刀手", "jiandaoshou,ye,victory"),
        ("🤞", "祈福手指", "qifu,haoyun,crossed"),
        ("🤟", "爱你手势", "aini,love,ily"),
        ("🤘", "摇滚手势", "yaogun,rock"),
        ("🤙", "666手势", "liuliuliu,callme,dadianhua"),
        ("👋", "挥手", "huishou,zaijian,hello,bye"),
        ("👏", "鼓掌", "guzhang,paishou,clap"),
        ("🙌", "欢呼举手", "huanhu,jushou,yay"),
        ("🙏", "合十拜托", "baituo,xiexie,heshi,please,pray"),
        ("🫶", "比心双手", "bixin,aixin,heart"),
        ("🫰", "比心捏指", "bixin,niezhi,snap"),
        ("💪", "加油肌肉", "jiayou,jirou,muscle"),
        ("🫵", "指着你", "zhizheni,ni,point"),
        ("👆", "向上指", "xiangshang,up"),
        ("👇", "向下指", "xiangxia,down"),
        ("👈", "向左指", "xiangzuo,left"),
        ("👉", "向右指", "xiangyou,right"),
        ("🫡", "敬礼", "jingli,salute"),  # note: salute doesn't take skin tone, handled cleanly below
    ]
    rows = []
    seen = set(existing_emojis)
    for sym, name, aliases, grp in u16_u17:
        if sym not in seen:
            seen.add(sym)
            rows.append(f"{sym}\t{name}\t{aliases}\t{grp}")
    for base, name, aliases in gesture_bases:
        if base == "🫡":
            continue
        for mod, t_cn, t_py in tones:
            sym = base + mod
            if sym not in seen:
                seen.add(sym)
                rows.append(f"{sym}\t{name}·{t_cn}\t{aliases},{t_py},fuse\tpeople")
    return rows


KAOMOJI_CURATED = [
    # 贴贴抱抱
    ("(っ´ω`c)", "贴贴", "tietie,tt,baobao,hug", "贴贴抱抱"),
    ("(づ｡◕‿‿◕｡)づ", "大抱抱", "baobao,bb,tietie,hug", "贴贴抱抱"),
    ("(⊃｡•́‿•̀｡)⊃", "张开双手抱", "baobao,bb,hug,tietie", "贴贴抱抱"),
    ("(/≧▽≦)/~┴┴", "开心掀桌", "kaixin,xianzhuo,kx", "贴贴抱抱"),
    ("(つ´∀`)つ", "扑过来抱", "baobao,puguolai,tietie", "贴贴抱抱"),
    ("(ɔˆ ³(ˆ⌣ˆc)", "亲亲贴贴", "qinqin,qq,tietie,kiss", "贴贴抱抱"),
    ("(*˘︶˘*).｡.:*♡", "幸福满足", "xingfu,manzu,tietie,love", "贴贴抱抱"),
    ("(｡･ω･｡)ﾉ♡", "比心给你", "bixin,bx,aixin,love", "贴贴抱抱"),
    ("(´,,•ω•,,)♡", "害羞心动", "haixiu,xindong,tietie", "贴贴抱抱"),
    ("♡(ӦｖӦ｡)", "超喜欢", "xihuan,xh,love,aixin", "贴贴抱抱"),
    ("(っ˘з(˘⌣˘ )", "贴脸亲亲", "qinqin,tielian,tietie", "贴贴抱抱"),
    ("⊂((・▽・))⊃", "熊抱", "xiongbao,baobao,hug", "贴贴抱抱"),
    # 开心卖萌
    ("(ﾉ>ω<)ﾉ", "耶开心", "kaixin,kx,ye,happy", "开心卖萌"),
    ("ヾ(≧▽≦*)o", "超兴奋", "xingfen,xf,kaixin,happy", "开心卖萌"),
    ("φ(゜▽゜*)♪", "开心哼歌", "kaixin,hengge,yinfu", "开心卖萌"),
    ("o(*^▽^*)┛", "嗨起来", "kaixin,hai,happy", "开心卖萌"),
    ("(๑•̀ㅂ•́)و✧", "干劲满满", "jiayou,ganjin,ok,nice", "开心卖萌"),
    ("ヽ(✿ﾟ▽ﾟ)ノ", "撒花欢迎", "sahua,huanying,kaixin", "开心卖萌"),
    ("(｡•̀ᴗ-)✧", "眨眼放电", "zhayan,wink,maimeng", "开心卖萌"),
    ("(✿◡‿◡)", "温柔微笑", "weixiao,wenrou,smile", "开心卖萌"),
    ("(=^･ω･^=)", "小猫咪", "maomi,mm,mao,cat,miao", "开心卖萌"),
    ("(=｀ω´=)", "傲娇猫猫", "aojiao,maomi,cat", "开心卖萌"),
    ("ฅ^•ﻌ•^ฅ", "举爪喵", "miao,maomi,cat,maimeng", "开心卖萌"),
    ("(・∀・)つ⑩", "给你硬币", "toubi,yingbi,geini", "开心卖萌"),
    ("(*^▽^*)", "灿烂笑", "kaixin,xiao,smile", "开心卖萌"),
    ("(≧∇≦)ﾉ", "挥手开心", "kaixin,huishou,hi", "开心卖萌"),
    ("(oﾟvﾟ)ノ", "来啦", "laila,huishou,hi", "开心卖萌"),
    # 无语摊手
    ("¯\\_(ツ)_/¯", "摊手无奈", "tanshou,wunai,shrug,suibian", "无语摊手"),
    ("(ー_ー)!!", "无语冷汗", "wuyu,wy,lenghan,sweat", "无语摊手"),
    ("(-_-;)", "尴尬无语", "ganga,wuyu,wy", "无语摊手"),
    ("(눈_눈)", "盯死你", "ding,wuyu,xieyan,stare", "无语摊手"),
    ("(¬_¬)", "斜眼嫌弃", "xieyan,xianqi,wuyu", "无语摊手"),
    ("(￣_,￣ )", "不屑哼", "buxie,heng,wuyu", "无语摊手"),
    ("(→_→)", "右斜眼", "xieyan,heshi,wuyu", "无语摊手"),
    ("(←_←)", "左斜眼", "xieyan,wuyu", "无语摊手"),
    ("(ˉ▽ˉ；)...", "勉强笑", "ganga,mianqiang,wuyu", "无语摊手"),
    ("(lll￢ω￢)", "满头黑线", "heixian,wuyu,ganga", "无语摊手"),
    ("(・-・*)", "发呆放空", "fadai,fangkong,dai", "无语摊手"),
    ("┐(￣ヘ￣)┌", "摊手摆烂", "tanshou,wunai,suibian", "无语摊手"),
    ("╮(╯_╰)╭", "没办法摊手", "tanshou,meibanfa,wunai", "无语摊手"),
    # 躺平摆烂
    ("_(:з」∠)_", "标准躺平", "tangping,tp,bailan,lei,xianyu", "躺平摆烂"),
    ("_(´ཀ`」 ∠)_", "吐血躺平", "tangping,tuxue,lei,bailan", "躺平摆烂"),
    ("(:3[▓▓]", "钻进被窝", "shuijiao,beiwo,wanan,tangping", "躺平摆烂"),
    ("(¦3[▓▓]", "已睡着", "shuijiao,wanan,sleep,tangping", "躺平摆烂"),
    ("(-.-)Zzz...", "呼呼大睡", "shuijiao,kun,wanan,zzz", "躺平摆烂"),
    ("(∪｡∪)｡｡｡zzZ", "安心睡觉", "shuijiao,wanan,sleep", "躺平摆烂"),
    ("＿|￣|○", "跪了orz", "orz,guile,fule,tangping", "躺平摆烂"),
    ("○|￣|_", "反向跪了", "orz,guile,tangping", "躺平摆烂"),
    ("(´-ωก`)", "揉眼好困", "kun,haokun,shuijiao,lei", "躺平摆烂"),
    ("(:3_ヽ)_", "融化咸鱼", "xianyu,ronghua,tangping,lei", "躺平摆烂"),
    ("_(┐「ε:)_", "侧躺摆烂", "tangping,bailan,lei", "躺平摆烂"),
    # 委屈哭哭
    ("(ಥ﹏ಥ)", "泪流满面", "ku,kuku,weiqu,cry,lei", "委屈哭哭"),
    ("(T_T)", "流泪T_T", "ku,liulei,cry,sad", "委屈哭哭"),
    ("(;´༎ຶД༎ຶ`)", "嚎啕大哭", "daku,ku,cry,beishang", "委屈哭哭"),
    ("(｡•́︿•̀｡)", "委屈巴巴", "weiqu,wq,nanguo,sad", "委屈哭哭"),
    ("(´;︵;`)", "眼泪汪汪", "weiqu,ku,nanguo", "委屈哭哭"),
    ("(っ- ‸ – ς)", "难过低头", "nanguo,weiqu,sad", "委屈哭哭"),
    ("(´；ω；`)", "哽咽委屈", "weiqu,ku,gengye", "委屈哭哭"),
    ("o(╥﹏╥)o", "哇哇大哭", "daku,ku,weiqu,cry", "委屈哭哭"),
    ("(｡í _ ì｡)", "失落沮丧", "shiluo,jusang,weiqu", "委屈哭哭"),
    ("(｡•́_•̀｡)", "可怜巴巴", "kelian,weiqu,sad", "委屈哭哭"),
    # 加油打气
    ("٩(｡•́‿•̀｡)۶", "冲鸭加油", "jiayou,jy,chongya,gogogo", "加油打气"),
    ("୧(๑•̀⌄•́๑)૭", "握拳加油", "jiayou,jy,woquan,fighting", "加油打气"),
    ("ヾ(◍°∇°◍)ﾉﾞ", "为你打call", "dacall,jiayou,bang", "加油打气"),
    ("(๑•̀ω•́๑)", "认真坚定", "renzhen,jiayou,ok", "加油打气"),
    ("✧*｡٩(ˊᗜˋ*)و✧*｡", "闪亮成功", "chenggong,jiayou,kaixin,ye", "加油打气"),
    ("(ง •̀_•́)ง", "努力奋斗", "jiayou,nuli,fendou,fight", "加油打气"),
    ("p(^_^)q", "加油必胜", "jiayou,bisheng,fight", "加油打气"),
    ("ヽ(•̀ω•́ )ゝ", "敬礼收到", "shoudao,jingli,ok,roger", "加油打气"),
    ("( •̀ ω •́ )✧", "自信满满", "zixin,jiayou,ok", "加油打气"),
    ("♪(^∇^*)", "轻松搞定", "gaoding,kaixin,nice", "加油打气"),
    # 吃瓜围观
    ("|ω・`)", "暗中观察", "guancha,toukan,chigua,peek", "吃瓜围观"),
    ("|•'-'•)و✧", "偷偷点赞", "dianzan,toukan,nice", "吃瓜围观"),
    ("( ﾟдﾟ)", "目瞪口呆", "jingdai,chijing,chigua", "吃瓜围观"),
    ("(°ロ°)", "惊掉下巴", "jingya,chijing,what", "吃瓜围观"),
    ("Σ( ° △ °|||)", "大吃一惊", "chijing,jingya,shock", "吃瓜围观"),
    ("(⊙_⊙)?", "满脸问号", "wenhao,yihuo,sha,what", "吃瓜围观"),
    ("(・_・?)", "困惑歪头", "kunhuo,waitou,wenhao", "吃瓜围观"),
    ("(ﾟДﾟ≡ﾟДﾟ)", "左右张望", "zhangwang,chigua,huang", "吃瓜围观"),
    ("φ(._. )", "记笔记", "jibiji,biji,xuexi,note", "吃瓜围观"),
    ("(￣﹃￣)", "流口水馋了", "koushui,chan,haochi,yum", "吃瓜围观"),
    ("(*ΦωΦ*)", "两眼放光", "fangguang,xingfen,chigua", "吃瓜围观"),
    # 打招呼
    ("(・ω・)ノ", "嗨打招呼", "hi,hello,nihao,dazhaohu", "打招呼"),
    ("(｡･ω･)ﾉﾞ", "早安挥手", "zaoan,nihao,hi,huishou", "打招呼"),
    ("ヾ(￣▽￣)Bye~Bye~", "拜拜再见", "baibai,zaijian,bye", "打招呼"),
    ("(*´▽｀)ノノ", "热情挥手", "huishou,hi,huanying", "打招呼"),
    ("(=ﾟωﾟ)ﾉ", "举手冒泡", "maopao,hi,nihao,jushou", "打招呼"),
    ("( ﾟ∀ﾟ)ﾉ", "你好呀", "nihao,hi,hello", "打招呼"),
    ("(´∀`)ﾉﾞ", "再见挥手", "zaijian,baibai,bye", "打招呼"),
    ("m(_ _)m", "鞠躬感谢", "jugong,ganxie,xiexie,duibuqi", "打招呼"),
    ("(ㅅ´ ˘ `)", "拜托谢谢", "xiexie,baituo,thanks", "打招呼"),
    # 颜艺整活
    ("(╯°□°）╯︵ ┻━┻", "暴躁掀桌", "xianzhuo,shengqi,angry,flip", "颜艺整活"),
    ("┬─┬ノ( º _ ºノ)", "默默放回桌子", "fanghui,lengjing,table", "颜艺整活"),
    ("┻━┻ ︵ヽ(`Д´)ﾉ︵ ┻━┻", "双手掀两桌", "xianzhuo,baozhao,angry", "颜艺整活"),
    ("(╬ Ò﹏Ó)", "气鼓鼓", "shengqi,qigugu,angry", "颜艺整活"),
    ("(ง'̀-'́)ง", "来单挑", "dantiao,dajia,fight", "颜艺整活"),
    ("(⌐■_■)", "戴墨镜酷", "mojing,ku,cool,shuaqi", "颜艺整活"),
    ("( •_•)>⌐■-■", "摘墨镜", "mojing,ku,cool", "颜艺整活"),
    ("༼ つ ◕_◕ ༽つ", "快交出来", "jiaochulai,giff,geiwo", "颜艺整活"),
    ("ʕ•ᴥ•ʔ", "小熊熊", "xiaoxiong,xiong,bear", "颜艺整活"),
    ("(╯▽╰ )", "装作没看见", "meikanjian,toupao,ganga", "颜艺整活"),
    ("ε=ε=ε=┏(゜ロ゜;)┛", "火速溜了", "liule,paolu,run,kuaitao", "颜艺整活"),
    ("┗|｀O′|┛ 嗷~~", "土拨鼠尖叫", "jianjiao,tuboshu,ao", "颜艺整活"),
    ("( ˘ ³˘)♥", "飞吻", "feiwen,qinqin,kiss", "颜艺整活"),
    ("(*￣3￣)╭", "么么哒", "memeda,qinqin,kiss", "颜艺整活"),
    ("(づ￣ 3￣)づ", "过来亲一口", "qinqin,memeda,baobao", "颜艺整活"),
    ("ψ(｀∇´)ψ", "邪恶计划", "xiee,huaixiao,evil", "颜艺整活"),
    ("╮(￣▽￣\"\")╭", "无可奈何", "wukenaihe,tanshou,wunai", "颜艺整活"),
]


def build_kaomoji_pack(existing_kaomojis):
    rows = []
    seen = set(existing_kaomojis)
    for body, label, triggers, sub in KAOMOJI_CURATED:
        escaped = body.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
        if escaped in seen or body in seen:
            continue
        seen.add(body)
        rows.append(f"{escaped}\t{label}\t{triggers}\t{sub}")
    return rows


# (symbol, name, categoryKey[math|arrow|punct|shape|unit|greek], aliases, subGroup)
SYMBOLS_PRO = [
    # 高等数学 / 逻辑 / 集合 / 线代 (math)
    ("∬", "二重积分", "math", "erchongjifen,jifen,ecjf,iint", "微积分"),
    ("∭", "三重积分", "math", "sanchongjifen,jifen,scjf,iiint", "微积分"),
    ("∮", "曲线积分", "math", "quxianjifen,huanjifen,oint", "微积分"),
    ("∯", "曲面积分", "math", "qumianjifen,oiint", "微积分"),
    ("∛", "立方根", "math", "lifanggen,lfg,cbrt,genhao", "代数"),
    ("∜", "四次方根", "math", "sicifanggen,genhao", "代数"),
    ("¬", "逻辑非", "math", "luojifei,fei,not,neg", "逻辑"),
    ("∧", "逻辑与", "math", "luojiyu,hequ,and,wedge", "逻辑"),
    ("∨", "逻辑或", "math", "luojihuo,xiqu,or,vee", "逻辑"),
    ("⊻", "逻辑异或", "math", "yihuo,xor", "逻辑"),
    ("⊢", "语法推导", "math", "tuidao,vdash,zhengming", "逻辑"),
    ("⊨", "语义蕴含", "math", "yunhan,models,satisfies", "逻辑"),
    ("⊤", "永真", "math", "yongzhen,top,true", "逻辑"),
    ("∄", "不存在", "math", "bucunzai,bcz,nexists", "逻辑"),
    ("∋", "包含元素", "math", "baohan,ni", "集合"),
    ("∌", "不含元素", "math", "buhan,notni", "集合"),
    ("⊄", "非子集", "math", "feiziji,nsubset", "集合"),
    ("⊊", "真子集neq", "math", "zhenziji,subsetneq", "集合"),
    ("∖", "集合差", "math", "jihecha,setminus", "集合"),
    ("∘", "函数复合", "math", "fuhe,circ,compose", "代数"),
    ("∙", "点乘", "math", "diancheng,dot,neiji", "代数"),
    ("∗", "卷积星号", "math", "juanji,conv,ast", "代数"),
    ("∼", "服从分布", "math", "fucong,xiangsi,sim", "概率"),
    ("≁", "不相似", "math", "buxiangsi,nsim", "关系"),
    ("≉", "不约等于", "math", "buyuedeng,napprox", "关系"),
    ("≜", "定义为", "math", "dingyiwei,def,triangleq", "关系"),
    ("≔", "赋值定义", "math", "fuzhi,dingyi,coloneq", "关系"),
    ("≢", "不恒等于", "math", "buhengdeng,nequiv", "关系"),
    ("≰", "不小于等于", "math", "buxiaoyudengyu,nleq", "关系"),
    ("≱", "不大于等于", "math", "budayudengyu,ngeq", "关系"),
    ("≺", "偏序前驱", "math", "qianqu,prec", "序关系"),
    ("≻", "偏序后继", "math", "houji,succ", "序关系"),
    ("⪯", "偏序小于等", "math", "pianxu,preceq", "序关系"),
    ("⪰", "偏序大于等", "math", "pianxu,succeq", "序关系"),
    ("ℕ", "自然数集N", "math", "ziranshu,zrs,nat,bbn", "数域"),
    ("ℤ", "整数集Z", "math", "zhengshu,zs,int,bbz", "数域"),
    ("ℚ", "有理数集Q", "math", "youlishu,yls,rat,bbq", "数域"),
    ("ℝ", "实数集R", "math", "shishu,ss,real,bbr", "数域"),
    ("ℂ", "复数集C", "math", "fushu,fs,complex,bbc", "数域"),
    ("ℙ", "概率P", "math", "gailv,gl,prob,bbp", "数域"),
    ("𝔼", "期望E", "math", "qiwang,qw,expect,bbe", "数域"),
    ("ℓ", "花体l", "math", "huatil,ell,length", "数域"),
    ("ℵ", "阿列夫", "math", "aliefu,aleph", "数域"),
    ("ℜ", "实部Re", "math", "shibu,realpart", "数域"),
    ("ℑ", "虚部Im", "math", "xubu,imagpart", "数域"),
    ("⌊", "左向下取整", "math", "quzheng,lfloor,floor", "括号"),
    ("⌋", "右向下取整", "math", "quzheng,rfloor,floor", "括号"),
    ("⌈", "左向上取整", "math", "quzheng,lceil,ceil", "括号"),
    ("⌉", "右向上取整", "math", "quzheng,rceil,ceil", "括号"),
    ("⟨", "左尖内积", "math", "neiji,langle,bra", "括号"),
    ("⟩", "右尖内积", "math", "neiji,rangle,ket", "括号"),
    ("‖", "范数双竖", "math", "fanshu,norm,shuangshu", "括号"),
    ("⋮", "竖省略号", "math", "shushenglve,vdots", "矩阵"),
    ("⋯", "中省略号", "math", "zhongshenglve,cdots", "矩阵"),
    ("⋱", "斜省略号", "math", "xieshenglve,ddots", "矩阵"),
    ("′", "一阶导撇", "math", "daoshu,pie,prime", "微积分"),
    ("″", "二阶导双撇", "math", "erjiedao,shuangpie,dprime", "微积分"),
    # 上下标数字 (math)
    ("⁰", "上标0", "math", "shangbiao0,sb0,sup0", "上标"),
    ("¹", "上标1", "math", "shangbiao1,sb1,sup1", "上标"),
    ("²", "平方上标2", "math", "pingfang,pf,shangbiao2,sup2", "上标"),
    ("³", "立方上标3", "math", "lifang,lf,shangbiao3,sup3", "上标"),
    ("⁴", "上标4", "math", "shangbiao4,sb4,sup4", "上标"),
    ("⁵", "上标5", "math", "shangbiao5,sb5,sup5", "上标"),
    ("⁶", "上标6", "math", "shangbiao6,sb6,sup6", "上标"),
    ("⁷", "上标7", "math", "shangbiao7,sb7,sup7", "上标"),
    ("⁸", "上标8", "math", "shangbiao8,sb8,sup8", "上标"),
    ("⁹", "上标9", "math", "shangbiao9,sb9,sup9", "上标"),
    ("⁺", "上标加号", "math", "shangbiaojia,supplus", "上标"),
    ("⁻", "上标减号", "math", "shangbiaojian,supminus", "上标"),
    ("ⁿ", "上标n次方", "math", "ncifang,shangbiaon,supn", "上标"),
    ("₀", "下标0", "math", "xiabiao0,xb0,sub0", "下标"),
    ("₁", "下标1", "math", "xiabiao1,xb1,sub1", "下标"),
    ("₂", "下标2", "math", "xiabiao2,xb2,sub2", "下标"),
    ("₃", "下标3", "math", "xiabiao3,xb3,sub3", "下标"),
    ("₄", "下标4", "math", "xiabiao4,xb4,sub4", "下标"),
    ("₅", "下标5", "math", "xiabiao5,xb5,sub5", "下标"),
    ("₆", "下标6", "math", "xiabiao6,xb6,sub6", "下标"),
    ("₇", "下标7", "math", "xiabiao7,xb7,sub7", "下标"),
    ("₈", "下标8", "math", "xiabiao8,xb8,sub8", "下标"),
    ("₉", "下标9", "math", "xiabiao9,xb9,sub9", "下标"),
    # 丰富箭头 (arrow)
    ("↖", "左上箭头", "arrow", "zuoshang,zs,jiantou,arrow", "方向"),
    ("↙", "左下箭头", "arrow", "zuoxia,zx,jiantou,arrow", "方向"),
    ("↩", "左弯返回", "arrow", "fanhui,chehui,return,arrow", "功能"),
    ("↪", "右弯转发", "arrow", "zhuanfa,forward,arrow", "功能"),
    ("↺", "逆时针旋转", "arrow", "nishizhen,xuanzhuan,undo,refresh", "功能"),
    ("↻", "顺时针刷新", "arrow", "shunshizhen,shuaxin,redo,refresh", "功能"),
    ("⇄", "左右互换", "arrow", "huhuan,jiaohuan,swap,arrow", "双向"),
    ("⇅", "上下互换", "arrow", "shangxia,huhuan,swap,arrow", "双向"),
    ("⇆", "逆向可逆", "arrow", "keni,fanying,arrow", "双向"),
    ("⇌", "化学可逆", "arrow", "kenifanying,pingheng,huaxue", "双向"),
    ("↦", "映射箭头", "arrow", "yingshe,mapsto,arrow", "映射"),
    ("↠", "满射箭头", "arrow", "manshe,surjection,arrow", "映射"),
    ("↣", "单射箭头", "arrow", "danshe,injection,arrow", "映射"),
    ("⟹", "长推出箭头", "arrow", "tuichu,implies,longarrow", "逻辑"),
    ("⟸", "长左推箭头", "arrow", "zuotui,impliedby,longarrow", "逻辑"),
    ("⟺", "长等价箭头", "arrow", "dengjia,iff,longarrow", "逻辑"),
    ("⟶", "长右箭头", "arrow", "changjiantou,rightarrow", "逻辑"),
    ("⟵", "长左箭头", "arrow", "changjiantou,leftarrow", "逻辑"),
    ("⟷", "长双箭头", "arrow", "changshuangjiantou,leftrightarrow", "逻辑"),
    ("➔", "粗右箭头", "arrow", "cujiantou,youjiantou,arrow", "装饰"),
    ("➜", "实心粗箭头", "arrow", "cujiantou,arrow", "装饰"),
    ("➤", "三角指示箭头", "arrow", "zhishi,jiantou,arrow", "装饰"),
    ("➥", "弯曲右箭头", "arrow", "wanqu,jiantou,arrow", "装饰"),
    ("⤴", "向上拐箭头", "arrow", "shangguai,jiantou,arrow", "装饰"),
    ("⤵", "向下拐箭头", "arrow", "xiaguai,jiantou,arrow", "装饰"),
    # 序号 / 分数 / 排版括号 (punct)
    ("⑪", "圆圈11", "punct", "shiyi,11,xuhao", "序号"),
    ("⑫", "圆圈12", "punct", "shier,12,xuhao", "序号"),
    ("⑬", "圆圈13", "punct", "shisan,13,xuhao", "序号"),
    ("⑭", "圆圈14", "punct", "shisi,14,xuhao", "序号"),
    ("⑮", "圆圈15", "punct", "shiwu,15,xuhao", "序号"),
    ("⑯", "圆圈16", "punct", "shiliu,16,xuhao", "序号"),
    ("⑰", "圆圈17", "punct", "shiqi,17,xuhao", "序号"),
    ("⑱", "圆圈18", "punct", "shiba,18,xuhao", "序号"),
    ("⑲", "圆圈19", "punct", "shijiu,19,xuhao", "序号"),
    ("⑳", "圆圈20", "punct", "ershi,20,xuhao", "序号"),
    ("❶", "黑圆1", "punct", "heiyuan1,xuhao,1", "黑圆序号"),
    ("❷", "黑圆2", "punct", "heiyuan2,xuhao,2", "黑圆序号"),
    ("❸", "黑圆3", "punct", "heiyuan3,xuhao,3", "黑圆序号"),
    ("❹", "黑圆4", "punct", "heiyuan4,xuhao,4", "黑圆序号"),
    ("❺", "黑圆5", "punct", "heiyuan5,xuhao,5", "黑圆序号"),
    ("❻", "黑圆6", "punct", "heiyuan6,xuhao,6", "黑圆序号"),
    ("❼", "黑圆7", "punct", "heiyuan7,xuhao,7", "黑圆序号"),
    ("❽", "黑圆8", "punct", "heiyuan8,xuhao,8", "黑圆序号"),
    ("❾", "黑圆9", "punct", "heiyuan9,xuhao,9", "黑圆序号"),
    ("❿", "黑圆10", "punct", "heiyuan10,xuhao,10", "黑圆序号"),
    ("Ⅵ", "罗马6", "punct", "luoma6,roman6,6", "罗马数字"),
    ("Ⅶ", "罗马7", "punct", "luoma7,roman7,7", "罗马数字"),
    ("Ⅷ", "罗马8", "punct", "luoma8,roman8,8", "罗马数字"),
    ("Ⅸ", "罗马9", "punct", "luoma9,roman9,9", "罗马数字"),
    ("Ⅹ", "罗马10", "punct", "luoma10,roman10,10", "罗马数字"),
    ("Ⅺ", "罗马11", "punct", "luoma11,roman11,11", "罗马数字"),
    ("Ⅻ", "罗马12", "punct", "luoma12,roman12,12", "罗马数字"),
    ("½", "二分之一", "punct", "erfenzhiyi,ban,half", "分数"),
    ("⅓", "三分之一", "punct", "sanfenzhiyi,third", "分数"),
    ("⅔", "三分之二", "punct", "sanfenzhier,twothirds", "分数"),
    ("¼", "四分之一", "punct", "sifenzhiyi,quarter", "分数"),
    ("¾", "四分之三", "punct", "sifenzhisan,threequarters", "分数"),
    ("⅛", "八分之一", "punct", "bafenzhiyi,eighth", "分数"),
    ("‽", "疑问感叹号", "punct", "yiwengantan,interrobang", "标点"),
    ("⁂", "三星标", "punct", "sanxingbiao,asterism", "标点"),
    ("❝", "装饰左引号", "punct", "yinhao,quote,zhuangshi", "排版"),
    ("❞", "装饰右引号", "punct", "yinhao,quote,zhuangshi", "排版"),
    ("«", "法文左引号", "punct", "zuoyinhao,guillemet", "排版"),
    ("»", "法文右引号", "punct", "youyinhao,guillemet", "排版"),
    ("〔〕", "六角括号", "punct", "liujiaokuohao,kuohao", "排版"),
    ("〈〉", "单书名号", "punct", "danshuminghao,kuohao", "排版"),
    ("〖〗", "空心方头括号", "punct", "kongxinfangtou,kuohao", "排版"),
    # 扑克 / 象棋 / 星座 / 复选框 / 装饰图形 (shape)
    ("♠", "黑桃", "shape", "heitao,ht,puke,spade", "扑克"),
    ("♣", "梅花", "shape", "meihua,mh,puke,club", "扑克"),
    ("♦", "方块扑克", "shape", "fangkuai,fk,puke,diamond", "扑克"),
    ("♤", "空心黑桃", "shape", "heitao,puke,spade", "扑克"),
    ("♧", "空心梅花", "shape", "meihua,puke,club", "扑克"),
    ("♢", "空心方块", "shape", "fangkuai,puke,diamond", "扑克"),
    ("♔", "白王", "shape", "baiwang,guowang,chess,king", "国际象棋"),
    ("♕", "白后", "shape", "baihou,huanghou,chess,queen", "国际象棋"),
    ("♖", "白车", "shape", "baiche,chess,rook", "国际象棋"),
    ("♗", "白象", "shape", "baixiang,chess,bishop", "国际象棋"),
    ("♘", "白马", "shape", "baima,chess,knight", "国际象棋"),
    ("♙", "白兵", "shape", "baibing,chess,pawn", "国际象棋"),
    ("♚", "黑王", "shape", "heiwang,chess,king", "国际象棋"),
    ("♛", "黑后", "shape", "heihou,chess,queen", "国际象棋"),
    ("♈", "白羊座", "shape", "baiyangzuo,byz,xingzuo,aries", "星座"),
    ("♉", "金牛座", "shape", "jinniuzuo,jnz,xingzuo,taurus", "星座"),
    ("♊", "双子座", "shape", "shuangzizuo,szz,xingzuo,gemini", "星座"),
    ("♋", "巨蟹座", "shape", "juxiezuo,jxz,xingzuo,cancer", "星座"),
    ("♌", "狮子座", "shape", "shizizuo,szz,xingzuo,leo", "星座"),
    ("♍", "处女座", "shape", "chunvzuo,cnz,xingzuo,virgo", "星座"),
    ("♎", "天秤座", "shape", "tianchengzuo,tcz,xingzuo,libra", "星座"),
    ("♏", "天蝎座", "shape", "tianxiezuo,txz,xingzuo,scorpio", "星座"),
    ("♐", "射手座", "shape", "sheshouzuo,ssz,xingzuo,sagittarius", "星座"),
    ("♑", "摩羯座", "shape", "mojiezuo,mjz,xingzuo,capricorn", "星座"),
    ("♒", "水瓶座", "shape", "shuipingzuo,spz,xingzuo,aquarius", "星座"),
    ("♓", "双鱼座", "shape", "shuangyuzuo,syz,xingzuo,pisces", "星座"),
    ("☐", "未勾选框", "shape", "fuxuankuang,todo,checkbox,weigouxuan", "复选框"),
    ("☑", "已勾选框", "shape", "yigouxuan,done,checkbox,gouxuan", "复选框"),
    ("☒", "叉号方框", "shape", "chahaokuang,checkbox", "复选框"),
    ("☀", "太阳符号", "shape", "taiyang,qingtian,sun", "天气装饰"),
    ("☁", "云朵符号", "shape", "yunduo,duoyun,cloud", "天气装饰"),
    ("☂", "雨伞符号", "shape", "yusan,xiayu,umbrella", "天气装饰"),
    ("❄", "雪花符号", "shape", "xuehua,xiaxue,snow", "天气装饰"),
    ("☽", "弯月符号", "shape", "yueliang,wanyue,moon", "天气装饰"),
    ("❀", "白色小花", "shape", "xiaohua,hua,flower", "天气装饰"),
    ("❁", "八瓣花", "shape", "hua,flower", "天气装饰"),
    ("☯", "太极阴阳", "shape", "taiji,yinyang,bagua", "符号"),
    ("⚛", "原子符号", "shape", "yuanzi,atom,wuli", "符号"),
    ("☘", "三叶草", "shape", "sanyecao,shamrock", "符号"),
    ("⚜", "鸢尾花徽", "shape", "yuanwei,fleur", "符号"),
]


def build_symbols_pro_pack(existing_repo_syms):
    rows = []
    seen = set(existing_repo_syms)
    for sym, name, cat_key, aliases, sub in SYMBOLS_PRO:
        if sym in seen:
            continue
        seen.add(sym)
        rows.append(f"{sym}\t{name}\t{cat_key}\t{aliases}\t{sub}")
    return rows


def main():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    existing_emojis, existing_kaomojis, existing_repo_syms = load_existing_assets()

    packs = {
        "emoji_flags.tsv": build_flags_pack(),
        "emoji_modern.tsv": build_modern_emoji_pack(existing_emojis),
        "kaomoji_ext.tsv": build_kaomoji_pack(existing_kaomojis),
        "symbols_pro.tsv": build_symbols_pro_pack(existing_repo_syms),
    }
    for fname, rows in packs.items():
        path = OUT_DIR / fname
        path.write_text("\n".join(rows) + "\n", encoding="utf-8")
        print(f"Wrote {path.relative_to(ROOT)}: {len(rows)} entries, {path.stat().st_size:,} bytes")


if __name__ == "__main__":
    main()
