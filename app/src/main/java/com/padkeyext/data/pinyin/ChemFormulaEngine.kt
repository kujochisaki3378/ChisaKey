package com.padkeyext.data.pinyin

import java.util.Locale

/**
 * Zero-bloat Chemical Formula, Ion, Equation & Compound Quick-Input Engine:
 *
 * 1. Universal `vc` mode (triggered via `vc...` in Chinese V-mode):
 *    - Auto-capitalizes IUPAC elements using frequency-weighted DP (`fe2o3` -> `Fe₂O₃`, `no3-` -> `NO₃⁻`, `cuso4.5h2o` -> `CuSO₄·5H₂O`)
 *    - Auto-converts stoichiometric subscripts & hydrate middle-dots (`al2(so4)3` -> `Al₂(SO₄)₃`, `2h2o` -> `2H₂O`)
 *    - Conflict-free charge vs subscript handling:
 *        * Explicit `^` separator is 100% unambiguous (`vcfe^3+` -> `Fe³⁺`, `vco2^-` -> `O₂⁻`, `vco^2-` -> `O²⁻`, `vc^14c` -> `¹⁴C`)
 *        * Implicit shorthand (`vcso42-` -> `SO₄²⁻`, `vcfe3+` -> `Fe³⁺`, `vcnh4+` -> `NH₄⁺`, `vco2-` -> `O²⁻` #1 & `O₂⁻` #2)
 *    - Full reaction equation formatting (`vc2h2+o2->2h2o` -> `2H₂ + O₂ ⟶ 2H₂O`, `vcn2+3h2==2nh3` -> `N₂ + 3H₂ ⇌ 2NH₃`)
 *    - Standalone chemistry symbols (`vc->` -> `⟶`, `vc==` -> `⇌`, `vc^` -> `↑`, `vcv` -> `↓`)
 *
 * 2. Common compound Pinyin-to-formula candidates (~140 high-frequency compounds):
 *    - Typing `liusuan` offers `H₂SO₄`, `eryanghuatan` offers `CO₂`, `putaotang` offers `C₆H₁₂O₆`, etc.
 */
object ChemFormulaEngine {

    private val subDigits = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '(' to '₍', ')' to '₎'
    )

    private val supChars = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '(' to '⁽', ')' to '⁾'
    )

    // Frequency-weighted IUPAC element table (higher score wins ambiguous lowercase splits, e.g. NO > No, NH > Nh, CO > Co)
    private val elementTable: Map<String, Pair<String, Int>> = mapOf(
        // Tier 1: Ultra-common organic & inorganic 1-letter elements
        "h" to ("H" to 100), "c" to ("C" to 100), "n" to ("N" to 98), "o" to ("O" to 100),
        "s" to ("S" to 92), "p" to ("P" to 88), "f" to ("F" to 84), "k" to ("K" to 88),
        "i" to ("I" to 82), "b" to ("B" to 78),
        // Tier 2: Very common 2-letter elements (score > sum of two rare/common 1-letter splits where appropriate)
        "na" to ("Na" to 198), "cl" to ("Cl" to 198), "ca" to ("Ca" to 196), "mg" to ("Mg" to 195),
        "al" to ("Al" to 195), "fe" to ("Fe" to 198), "cu" to ("Cu" to 196), "zn" to ("Zn" to 195),
        "ag" to ("Ag" to 194), "ba" to ("Ba" to 194), "si" to ("Si" to 194), "mn" to ("Mn" to 194),
        "cr" to ("Cr" to 194), "br" to ("Br" to 194), "li" to ("Li" to 192), "be" to ("Be" to 190),
        "he" to ("He" to 188), "ne" to ("Ne" to 188), "ar" to ("Ar" to 188), "hg" to ("Hg" to 192),
        "pb" to ("Pb" to 192), "pt" to ("Pt" to 190), "au" to ("Au" to 192), "sn" to ("Sn" to 165),
        "ni" to ("Ni" to 170), "ti" to ("Ti" to 185), "sr" to ("Sr" to 185), "rb" to ("Rb" to 185),
        "cs" to ("Cs" to 150), "cd" to ("Cd" to 182), "bi" to ("Bi" to 150), "as" to ("As" to 182),
        "se" to ("Se" to 182), "kr" to ("Kr" to 180), "xe" to ("Xe" to 180), "sb" to ("Sb" to 160),
        "te" to ("Te" to 180), "ga" to ("Ga" to 178), "ge" to ("Ge" to 178), "zr" to ("Zr" to 178),
        "mo" to ("Mo" to 178), "pd" to ("Pd" to 178), "ru" to ("Ru" to 175), "rh" to ("Rh" to 175),
        "ir" to ("Ir" to 175), "la" to ("La" to 172), "ce" to ("Ce" to 172), "nd" to ("Nd" to 172),
        "eu" to ("Eu" to 172), "gd" to ("Gd" to 172), "yb" to ("Yb" to 172), "hf" to ("Hf" to 140),
        "ta" to ("Ta" to 172), "re" to ("Re" to 172), "tl" to ("Tl" to 172), "th" to ("Th" to 172),
        "pu" to ("Pu" to 170), "ra" to ("Ra" to 170), "rn" to ("Rn" to 170),
        // Carefully weighted 2-letter elements that collide with 1+1 letter pairs (CO vs Co, IN vs In, OS vs Os, SC vs Sc, PO vs Po, CN vs Cn, NO vs No, NH vs Nh)
        "co" to ("Co" to 145), // C(100)+O(100)=200 beats Co(145) for CO2/Na2CO3; CoCl2 still gets both candidates!
        "in" to ("In" to 140), // I(82)+N(98)=180
        "os" to ("Os" to 140), // O(100)+S(92)=192
        "sc" to ("Sc" to 140), // S(92)+C(100)=192
        "po" to ("Po" to 135), // P(88)+O(100)=188
        "cn" to ("Cn" to 90),  // C(100)+N(98)=198 beats Cn(90) for CN- / Fe(CN)6
        "no" to ("No" to 90),  // N(98)+O(100)=198 beats No(90) for NO3-
        "nh" to ("Nh" to 90),  // N(98)+H(100)=198 beats Nh(90) for NH3/NH4+
        "bh" to ("Bh" to 90),  // B(78)+H(100)=178 beats Bh(90) for BH4-
        "hs" to ("Hs" to 90),  // H(100)+S(92)=192 beats Hs(90) for HS-
        "cf" to ("Cf" to 95),  // C(100)+F(84)=184 beats Cf(95) for CF4
        "ho" to ("Ho" to 95),  // H(100)+O(100)=200 beats Ho(95) for HO-
        "np" to ("Np" to 95),  // N(98)+P(88)=186
        "ac" to ("Ac" to 155), "am" to ("Am" to 155), "at" to ("At" to 155), "bk" to ("Bk" to 145),
        "cm" to ("Cm" to 145), "db" to ("Db" to 140), "ds" to ("Ds" to 140), "dy" to ("Dy" to 160),
        "er" to ("Er" to 160), "es" to ("Es" to 140), "fl" to ("Fl" to 135), "fm" to ("Fm" to 140),
        "fr" to ("Fr" to 160), "lr" to ("Lr" to 140), "lu" to ("Lu" to 160), "lv" to ("Lv" to 135),
        "mc" to ("Mc" to 135), "md" to ("Md" to 140), "mt" to ("Mt" to 140), "nb" to ("Nb" to 150),
        "og" to ("Og" to 135), "pa" to ("Pa" to 155), "pm" to ("Pm" to 155), "pr" to ("Pr" to 160),
        "rf" to ("Rf" to 140), "rg" to ("Rg" to 140), "sg" to ("Sg" to 140), "sm" to ("Sm" to 160),
        "tb" to ("Tb" to 160), "tc" to ("Tc" to 160), "tm" to ("Tm" to 160), "ts" to ("Ts" to 135),
        // Remaining 1-letter elements
        "v" to ("V" to 72), "w" to ("W" to 74), "y" to ("Y" to 72), "u" to ("U" to 74)
    )

    // Curated high-frequency ions so shorthand without `^` ALWAYS puts the exact chemical form first
    private val commonIonMap: Map<String, List<Pair<String, String>>> = mapOf(
        "h+" to listOf("H⁺" to "氢离子"),
        "h3o+" to listOf("H₃O⁺" to "水合氢离子"),
        "li+" to listOf("Li⁺" to "锂离子"),
        "na+" to listOf("Na⁺" to "钠离子"),
        "k+" to listOf("K⁺" to "钾离子"),
        "ag+" to listOf("Ag⁺" to "银离子"),
        "nh4+" to listOf("NH₄⁺" to "铵根离子"),
        "cu+" to listOf("Cu⁺" to "亚铜离子"),
        "cu2+" to listOf("Cu²⁺" to "铜离子"),
        "mg2+" to listOf("Mg²⁺" to "镁离子"),
        "ca2+" to listOf("Ca²⁺" to "钙离子"),
        "ba2+" to listOf("Ba²⁺" to "钡离子"),
        "zn2+" to listOf("Zn²⁺" to "锌离子"),
        "fe2+" to listOf("Fe²⁺" to "亚铁离子"),
        "fe3+" to listOf("Fe³⁺" to "铁离子"),
        "al3+" to listOf("Al³⁺" to "铝离子"),
        "cr3+" to listOf("Cr³⁺" to "铬离子"),
        "mn2+" to listOf("Mn²⁺" to "锰离子"),
        "pb2+" to listOf("Pb²⁺" to "铅离子"),
        "hg2+" to listOf("Hg²⁺" to "汞离子"),
        "hg22+" to listOf("Hg₂²⁺" to "亚汞离子"),
        "sn2+" to listOf("Sn²⁺" to "亚锡离子"),
        "sn4+" to listOf("Sn⁴⁺" to "锡离子"),
        "ni2+" to listOf("Ni²⁺" to "镍离子"),
        "co2+" to listOf("Co²⁺" to "钴离子"),
        "oh-" to listOf("OH⁻" to "氢氧根"),
        "f-" to listOf("F⁻" to "氟离子"),
        "cl-" to listOf("Cl⁻" to "氯离子"),
        "br-" to listOf("Br⁻" to "溴离子"),
        "i-" to listOf("I⁻" to "碘离子"),
        "o2-" to listOf("O²⁻" to "氧离子", "O₂⁻" to "超氧离子"),
        "o22-" to listOf("O₂²⁻" to "过氧离子"),
        "s2-" to listOf("S²⁻" to "硫离子"),
        "hs-" to listOf("HS⁻" to "硫氢根"),
        "no3-" to listOf("NO₃⁻" to "硝酸根"),
        "no2-" to listOf("NO₂⁻" to "亚硝酸根"),
        "so42-" to listOf("SO₄²⁻" to "硫酸根"),
        "so32-" to listOf("SO₃²⁻" to "亚硫酸根"),
        "hso4-" to listOf("HSO₄⁻" to "硫酸氢根"),
        "hso3-" to listOf("HSO₃⁻" to "亚硫酸氢根"),
        "s2o32-" to listOf("S₂O₃²⁻" to "硫代硫酸根"),
        "co32-" to listOf("CO₃²⁻" to "碳酸根"),
        "hco3-" to listOf("HCO₃⁻" to "碳酸氢根"),
        "po43-" to listOf("PO₄³⁻" to "磷酸根"),
        "hpo42-" to listOf("HPO₄²⁻" to "磷酸氢根"),
        "h2po4-" to listOf("H₂PO₄⁻" to "磷酸二氢根"),
        "clo-" to listOf("ClO⁻" to "次氯酸根"),
        "clo2-" to listOf("ClO₂⁻" to "亚氯酸根"),
        "clo3-" to listOf("ClO₃⁻" to "氯酸根"),
        "clo4-" to listOf("ClO₄⁻" to "高氯酸根"),
        "mno4-" to listOf("MnO₄⁻" to "高锰酸根"),
        "mno42-" to listOf("MnO₄²⁻" to "锰酸根"),
        "cr2o72-" to listOf("Cr₂O₇²⁻" to "重铬酸根"),
        "cro42-" to listOf("CrO₄²⁻" to "铬酸根"),
        "c2o42-" to listOf("C₂O₄²⁻" to "草酸根"),
        "ch3coo-" to listOf("CH₃COO⁻" to "醋酸根"),
        "cn-" to listOf("CN⁻" to "氰根"),
        "scn-" to listOf("SCN⁻" to "硫氰酸根"),
        "sio32-" to listOf("SiO₃²⁻" to "硅酸根"),
        "alo2-" to listOf("AlO₂⁻" to "偏铝酸根"),
        "al(oh)4-" to listOf("[Al(OH)₄]⁻" to "四羟基合铝酸根", "Al(OH)₄⁻" to "离子"),
        "n3-" to listOf("N³⁻" to "氮离子", "N₃⁻" to "叠氮根")
    )

    // Common Chinese compound pinyin -> list of (formula, short note)
    private val pinyinCompounds: Map<String, List<Pair<String, String>>> = mapOf(
        "shui" to listOf("H₂O" to "水"),
        "zhongshui" to listOf("D₂O" to "重水"),
        "shuangyangshui" to listOf("H₂O₂" to "过氧化氢"),
        "guoyanghuaqing" to listOf("H₂O₂" to "双氧水"),
        "yangqi" to listOf("O₂" to "氧气"),
        "chouyang" to listOf("O₃" to "臭氧"),
        "qingqi" to listOf("H₂" to "氢气"),
        "danqi" to listOf("N₂" to "氮气"),
        "lvqi" to listOf("Cl₂" to "氯气"),
        "fuqi" to listOf("F₂" to "氟气"),
        "xiu" to listOf("Br₂" to "液溴"),
        "anqi" to listOf("NH₃" to "氨气"),
        "anshui" to listOf("NH₃·H₂O" to "氨水"),
        "eryanghuatan" to listOf("CO₂" to "二氧化碳"),
        "yiyanghuatan" to listOf("CO" to "一氧化碳"),
        "eryanghualiu" to listOf("SO₂" to "二氧化硫"),
        "sanyanghualiu" to listOf("SO₃" to "三氧化硫"),
        "liuhuaqing" to listOf("H₂S" to "硫化氢"),
        "yiyanghuadan" to listOf("NO" to "一氧化氮"),
        "eryanghuadan" to listOf("NO₂" to "二氧化氮"),
        "yiyanghuaerdan" to listOf("N₂O" to "笑气"),
        "eryanghuagui" to listOf("SiO₂" to "二氧化硅"),
        "eryanghuameng" to listOf("MnO₂" to "二氧化锰"),
        "eryanghuatai" to listOf("TiO₂" to "二氧化钛"),
        "wuyanghuaerlin" to listOf("P₂O₅" to "五氧化二磷"),
        "yanghuagai" to listOf("CaO" to "生石灰"),
        "shengshihui" to listOf("CaO" to "氧化钙"),
        "yanghuamei" to listOf("MgO" to "氧化镁"),
        "yanghualv" to listOf("Al₂O₃" to "氧化铝"),
        "yanghuatong" to listOf("CuO" to "氧化铜"),
        "yanghuayatong" to listOf("Cu₂O" to "氧化亚铜"),
        "yanghuatie" to listOf("Fe₂O₃" to "三氧化二铁"),
        "sanyanghuaertie" to listOf("Fe₂O₃" to "氧化铁"),
        "siyanghuasantie" to listOf("Fe₃O₄" to "四氧化三铁"),
        "yanghuayatie" to listOf("FeO" to "氧化亚铁"),
        "yanghuana" to listOf("Na₂O" to "氧化钠"),
        "guoyanghuana" to listOf("Na₂O₂" to "过氧化钠"),
        "yanghuaxin" to listOf("ZnO" to "氧化锌"),
        // Acids
        "liusuan" to listOf("H₂SO₄" to "硫酸"),
        "yaliusuan" to listOf("H₂SO₃" to "亚硫酸"),
        "yansuan" to listOf("HCl" to "盐酸"),
        "lvhuaqing" to listOf("HCl" to "氯化氢"),
        "xiaosuan" to listOf("HNO₃" to "硝酸"),
        "yaxiaosuan" to listOf("HNO₂" to "亚硝酸"),
        "tansuan" to listOf("H₂CO₃" to "碳酸"),
        "linsuan" to listOf("H₃PO₄" to "磷酸"),
        "qingfusuan" to listOf("HF" to "氢氟酸"),
        "cilisuan" to listOf("HClO" to "次氯酸"),
        "cilusuan" to listOf("HClO" to "次氯酸"),
        "cilvsuan" to listOf("HClO" to "次氯酸"),
        "gaolvsuan" to listOf("HClO₄" to "高氯酸"),
        "guisuan" to listOf("H₂SiO₃" to "硅酸"),
        "pengsuan" to listOf("H₃BO₃" to "硼酸"),
        "cusuan" to listOf("CH₃COOH" to "乙酸"),
        "yisuan" to listOf("CH₃COOH" to "醋酸"),
        "jiasuan" to listOf("HCOOH" to "蚁酸"),
        "caosuan" to listOf("H₂C₂O₄" to "乙二酸"),
        "benjiasuan" to listOf("C₆H₅COOH" to "苯甲酸"),
        // Bases
        "qingyanghuana" to listOf("NaOH" to "烧碱"),
        "shaojian" to listOf("NaOH" to "氢氧化钠"),
        "qingyanghuajia" to listOf("KOH" to "氢氧化钾"),
        "qingyanghuagai" to listOf("Ca(OH)₂" to "熟石灰"),
        "shushihui" to listOf("Ca(OH)₂" to "氢氧化钙"),
        "qingyanghuabei" to listOf("Ba(OH)₂" to "氢氧化钡"),
        "qingyanghuamei" to listOf("Mg(OH)₂" to "氢氧化镁"),
        "qingyanghualv" to listOf("Al(OH)₃" to "氢氧化铝"),
        "qingyanghuatong" to listOf("Cu(OH)₂" to "氢氧化铜"),
        "qingyanghuatie" to listOf("Fe(OH)₃" to "氢氧化铁"),
        "qingyanghuayatie" to listOf("Fe(OH)₂" to "氢氧化亚铁"),
        // Salts
        "lvhuana" to listOf("NaCl" to "食盐"),
        "shiyan" to listOf("NaCl" to "氯化钠"),
        "lvhuajia" to listOf("KCl" to "氯化钾"),
        "lvhuagai" to listOf("CaCl₂" to "氯化钙"),
        "lvhuamei" to listOf("MgCl₂" to "氯化镁"),
        "lvhuabei" to listOf("BaCl₂" to "氯化钡"),
        "lvhuayin" to listOf("AgCl" to "氯化银"),
        "lvhuaan" to listOf("NH₄Cl" to "氯化铵"),
        "lvhuatie" to listOf("FeCl₃" to "氯化铁"),
        "lvhuayatie" to listOf("FeCl₂" to "氯化亚铁"),
        "lvhuatong" to listOf("CuCl₂" to "氯化铜"),
        "tansuanna" to listOf("Na₂CO₃" to "纯碱/苏打"),
        "chunjian" to listOf("Na₂CO₃" to "碳酸钠"),
        "tansuanqingna" to listOf("NaHCO₃" to "小苏打"),
        "xiaosuda" to listOf("NaHCO₃" to "碳酸氢钠"),
        "tansuangai" to listOf("CaCO₃" to "石灰石"),
        "tansuanjia" to listOf("K₂CO₃" to "碳酸钾"),
        "tansuanbei" to listOf("BaCO₃" to "碳酸钡"),
        "tansuanan" to listOf("(NH₄)₂CO₃" to "碳酸铵"),
        "tansuanqingan" to listOf("NH₄HCO₃" to "碳酸氢铵"),
        "liusuanna" to listOf("Na₂SO₄" to "硫酸钠"),
        "liusuantong" to listOf("CuSO₄" to "硫酸铜", "CuSO₄·5H₂O" to "胆矾"),
        "danfan" to listOf("CuSO₄·5H₂O" to "五水硫酸铜"),
        "liusuanbei" to listOf("BaSO₄" to "硫酸钡"),
        "liusuangai" to listOf("CaSO₄" to "硫酸钙"),
        "liusuanxin" to listOf("ZnSO₄" to "硫酸锌"),
        "liusuanmei" to listOf("MgSO₄" to "硫酸镁"),
        "liusuanyatie" to listOf("FeSO₄" to "硫酸亚铁"),
        "liusuantie" to listOf("Fe₂(SO₄)₃" to "硫酸铁"),
        "liusuanlv" to listOf("Al₂(SO₄)₃" to "硫酸铝"),
        "liusuanan" to listOf("(NH₄)₂SO₄" to "硫酸铵"),
        "mingfan" to listOf("KAl(SO₄)₂·12H₂O" to "十二水硫酸铝钾"),
        "xiaosuanna" to listOf("NaNO₃" to "硝酸钠"),
        "xiaosuanjia" to listOf("KNO₃" to "硝酸钾"),
        "xiaosuanyin" to listOf("AgNO₃" to "硝酸银"),
        "xiaosuanan" to listOf("NH₄NO₃" to "硝酸铵"),
        "xiaosuantong" to listOf("Cu(NO₃)₂" to "硝酸铜"),
        "gaomengsuanjia" to listOf("KMnO₄" to "高锰酸钾"),
        "lvsuanjia" to listOf("KClO₃" to "氯酸钾"),
        "cilvsuanna" to listOf("NaClO" to "次氯酸钠"),
        "cilvsuangai" to listOf("Ca(ClO)₂" to "漂白粉"),
        "zhonggesuanjia" to listOf("K₂Cr₂O₇" to "重铬酸钾"),
        "chonggesuanjia" to listOf("K₂Cr₂O₇" to "重铬酸钾"),
        "liudailiusuanna" to listOf("Na₂S₂O₃" to "大苏打/海波"),
        "qinghuajia" to listOf("KCN" to "氰化钾"),
        "qinghuana" to listOf("NaCN" to "氰化钠"),
        "dianhuajia" to listOf("KI" to "碘化钾"),
        "xiuhuayin" to listOf("AgBr" to "溴化银"),
        "tanhaigai" to listOf("CaC₂" to "电石"),
        "tanhuagai" to listOf("CaC₂" to "电石"),
        // Organics
        "jiawan" to listOf("CH₄" to "甲烷"),
        "yiwan" to listOf("C₂H₆" to "乙烷"),
        "bingwan" to listOf("C₃H₈" to "丙烷"),
        "dingwan" to listOf("C₄H₁₀" to "丁烷"),
        "yixi" to listOf("C₂H₄" to "乙烯"),
        "yique" to listOf("C₂H₂" to "乙炔"),
        "ben" to listOf("C₆H₆" to "苯"),
        "jiaben" to listOf("C₇H₈" to "甲苯"),
        "jiachun" to listOf("CH₃OH" to "甲醇"),
        "yichun" to listOf("C₂H₅OH" to "乙醇/酒精"),
        "jiujing" to listOf("C₂H₅OH" to "乙醇"),
        "jiaquan" to listOf("HCHO" to "甲醛"),
        "yiquan" to listOf("CH₃CHO" to "乙醛"),
        "bingtong" to listOf("CH₃COCH₃" to "丙酮"),
        "benfen" to listOf("C₆H₅OH" to "苯酚"),
        "yisuanyizhi" to listOf("CH₃COOC₂H₅" to "乙酸乙酯"),
        "putaotang" to listOf("C₆H₁₂O₆" to "葡萄糖"),
        "zhetang" to listOf("C₁₂H₂₂O₁₁" to "蔗糖"),
        "niaosu" to listOf("CO(NH₂)₂" to "尿素")
    )

    private val chemSymbols: List<Triple<String, String, String>> = listOf(
        Triple("->", "⟶", "反应箭头"),
        Triple("=>", "⟹", "双线箭头"),
        Triple("==", "⇌", "可逆反应"),
        Triple("<->", "⇌", "可逆反应"),
        Triple("^", "↑", "气体符号"),
        Triple("v", "↓", "沉淀符号"),
        Triple(".", "·", "结晶水点"),
        Triple("delta", "Δ", "加热符号"),
        Triple("deg", "℃", "摄氏度"),
        Triple("h2o", "H₂O", "水"),
        Triple("co2", "CO₂", "二氧化碳"),
        Triple("h2so4", "H₂SO₄", "硫酸"),
        Triple("nh4+", "NH₄⁺", "铵根"),
        Triple("so42-", "SO₄²⁻", "硫酸根")
    )

    fun isChemModeRaw(raw: String): Boolean =
        raw.length >= 2 && (raw[0] == 'v' || raw[0] == 'V') && (raw[1] == 'c' || raw[1] == 'C')

    fun shouldAcceptChemChar(raw: String, ch: Char): Boolean {
        if (!isChemModeRaw(raw)) return false
        return ch in '0'..'9' || ch in "+-()[]=.^><*'" || ch in 'A'..'Z' || ch in 'a'..'z'
    }

    /**
     * Normalizes symbols tapped from 123 numpad, flick-up labels, or the Symbol Panel
     * into ASCII chemical formula tokens so switching panels NEVER interrupts `vc` mode.
     * Returns null if [text] is not a chemical formula character/operator.
     */
    fun normalizeChemInputText(text: String): String? {
        if (text.isEmpty() || text.length > 4) return null
        val mapped = when (text) {
            "＋" -> "+"
            "－", "—", "–" -> "-"
            "（" -> "("
            "）" -> ")"
            "［", "【" -> "["
            "］", "】" -> "]"
            "。", "·", "・" -> "."
            "＝" -> "="
            "×" -> "*"
            "→", "⟶", "⟹" -> "->"
            "⇌", "⇄", "↔" -> "=="
            "↑" -> "^"
            "↓" -> "v"
            else -> text
        }
        return if (mapped.isNotEmpty() && mapped.all { shouldAcceptChemChar("vc", it) }) mapped else null
    }

    fun lookupPinyinCompounds(cleanPinyin: String, consumedLen: Int): List<ImeCandidate> {
        val entries = pinyinCompounds[cleanPinyin] ?: return emptyList()
        return entries.map { (formula, note) ->
            ImeCandidate(
                text = formula,
                annotation = "化学式·$note",
                consumedLength = consumedLen
            )
        }
    }

    fun query(rawInput: String): List<ImeCandidate> {
        if (!isChemModeRaw(rawInput)) return emptyList()
        val len = rawInput.length
        val body = rawInput.substring(2).trim()
        val out = ArrayList<ImeCandidate>(10)
        val seen = HashSet<String>()

        fun emit(text: String, note: String = "") {
            if (text.isNotEmpty() && seen.add(text)) {
                out.add(ImeCandidate(text = text, annotation = note, consumedLength = len))
            }
        }

        if (body.isEmpty()) {
            // Helpful quick-pick starter palette when user just typed "vc"
            emit("H₂O", "示例: vch2o")
            emit("CO₂", "vcco2")
            emit("H₂SO₄", "vch2so4")
            emit("SO₄²⁻", "vcso42-")
            emit("Fe³⁺", "vcfe3+")
            emit("⟶", "vc->")
            emit("⇌", "vc==")
            emit("↑", "vc^")
            emit("↓", "vcv")
            emit("Δ", "加热")
            return out
        }

        val low = body.lowercase(Locale.ROOT)

        // 1. Standalone reaction symbols
        when (low) {
            "->", ">" -> { emit("⟶", "反应"); emit("→", "箭头"); emit("⟹", "推出"); return out }
            "==", "<->", "<=>" -> { emit("⇌", "可逆"); emit("═", "等号"); emit("⇄", "可逆"); return out }
            "^" -> { emit("↑", "气体"); emit("↓", "沉淀"); return out }
            "v" -> { emit("↓", "沉淀"); emit("↑", "气体"); return out }
            "." -> { emit("·", "结晶水"); return out }
            "delta" -> { emit("Δ", "加热"); return out }
            "deg" -> { emit("℃", "摄氏度"); emit("°", "度"); return out }
        }

        // 2. Full chemical equation containing `->`, `=>`, `==`, or `<->`
        val arrowMatch = Regex("(<->|<=>|==|=>|->)").find(body)
        if (arrowMatch != null) {
            val arrowSym = when (arrowMatch.value) {
                "==", "<->", "<=>" -> " ⇌ "
                "=>" -> " ⟹ "
                else -> " ⟶ "
            }
            val leftRaw = body.substring(0, arrowMatch.range.first)
            val rightRaw = body.substring(arrowMatch.range.last + 1)
            val leftFmt = formatEquationSide(leftRaw)
            val rightFmt = formatEquationSide(rightRaw)
            emit("$leftFmt$arrowSym$rightFmt", "方程式")
            return out
        }

        // 3. Curated common ions (exact match)
        commonIonMap[low]?.forEach { (formula, note) -> emit(formula, note) }

        // 4. General parser (handles hydrates `cuso4.5h2o`, explicit `^` charges/isotopes, and implicit ions)
        val parsedList = parseFormulaOrIon(body)
        for ((formula, note) in parsedList) {
            emit(formula, note)
        }

        // 5. Also match Chinese compound pinyin directly under `vc` (e.g. `vcliusuan` -> `H₂SO₄`)
        pinyinCompounds[low]?.forEach { (formula, note) -> emit(formula, note) }

        // 6. Prefix-match chem symbols if still short
        if (out.isEmpty()) {
            chemSymbols.filter { it.first.startsWith(low) }.forEach { emit(it.second, it.third) }
        }

        return out
    }

    private fun formatEquationSide(side: String): String {
        if (side.isBlank()) return ""
        return side.split('+')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" + ") { term ->
                parseFormulaOrIon(term).firstOrNull()?.first ?: term
            }
    }

    /**
     * Parses a single chemical formula, hydrate (`CuSO4.5H2O`), isotope (`^14C`), or ion (`SO4^2-`, `SO42-`, `O2-`).
     * Returns 1..3 ranked candidates `(formatted, note)`.
     */
    fun parseFormulaOrIon(raw: String): List<Pair<String, String>> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Split hydrates separated by `.` or `*` (e.g. cuso4.5h2o -> CuSO₄·5H₂O)
        if (trimmed.contains('.') || trimmed.contains('*')) {
            val parts = trimmed.split('.', '*').filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                val formatted = parts.joinToString("·") { part ->
                    parseSingleUnit(part).firstOrNull()?.first ?: part
                }
                return listOf(formatted to "水合物")
            }
        }
        return parseSingleUnit(trimmed)
    }

    private fun parseSingleUnit(unit: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(3)
        val seen = HashSet<String>()
        fun add(text: String, note: String) {
            if (text.isNotEmpty() && seen.add(text)) out.add(text to note)
        }

        // Case A: Explicit superscript `^` (zero ambiguity!)
        // Supports BOTH trailing charge (`so4^2-`, `o2^-`, `fe^3+`) AND leading isotope (`^14c`, `^235u`)
        if (unit.contains('^')) {
            val formatted = formatExplicitCaret(unit)
            add(formatted, "精确上标")
            return out
        }

        // Case B: Trailing charge sign `+` or `-` without `^`
        if (unit.length >= 2 && (unit.last() == '+' || unit.last() == '-')) {
            val sign = unit.last()
            val beforeSign = unit.dropLast(1)
            // Find trailing digits before sign
            var dStart = beforeSign.length
            while (dStart > 0 && beforeSign[dStart - 1].isDigit()) dStart--
            val baseStr = beforeSign.substring(0, dStart)
            val trailingDigits = beforeSign.substring(dStart)

            if (baseStr.isNotEmpty()) {
                val baseVariants = formatNeutralFormulaVariants(baseStr)
                val primaryBase = baseVariants.firstOrNull() ?: baseStr
                val signSup = supChars[sign] ?: sign

                when {
                    trailingDigits.isEmpty() -> {
                        // e.g. oh-, na+, cl-
                        add("$primaryBase$signSup", "离子")
                    }
                    trailingDigits.length >= 2 -> {
                        // e.g. so42- -> sub="4", charge="2-" -> SO₄²⁻ (primary), AND SO₄₂⁻ (secondary if huge subscript)
                        val subPart = toSubscript(trailingDigits.dropLast(1))
                        val chgPart = toSuperscript(trailingDigits.last().toString() + sign)
                        add("$primaryBase$subPart$chgPart", "离子")
                        val allSub = toSubscript(trailingDigits)
                        add("$primaryBase$allSub$signSup", "下标+单电荷")
                    }
                    else -> {
                        // Exactly 1 trailing digit before +/- (e.g., fe3+, cu2+, o2-, nh4+, no3-)
                        val digit = trailingDigits[0]
                        val asCharge = "$primaryBase${toSuperscript("$digit$sign")}"
                        val asSubscript = "$primaryBase${toSubscript(digit.toString())}$signSup"
                        val isSingleElement = countElements(primaryBase) <= 1 && !primaryBase.contains('(') && !primaryBase.contains('[')
                        if (isSingleElement && digit in '2'..'7') {
                            // Single atom like Fe3+, Cu2+, O2-, Al3+: charge first, polyatomic homonuclear (O2-, N3-) second!
                            add(asCharge, "离子电荷")
                            add(asSubscript, "下标+单电荷")
                        } else {
                            // Polyatomic like NH4+, NO3-, MnO4-: subscript first, charge second!
                            add(asSubscript, "原子团离子")
                            if (digit in '2'..'6') add(asCharge, "多价电荷")
                        }
                    }
                }
                return out
            }
        }

        // Case C: Neutral compound / molecule (may have leading stoichiometric coefficient, e.g. 2h2o -> 2H₂O)
        val variants = formatNeutralFormulaVariants(unit)
        variants.forEachIndexed { idx, v ->
            add(v, if (idx == 0) "化学式" else "备选")
        }
        return out
    }

    private fun formatExplicitCaret(unit: String): String {
        val sb = StringBuilder(unit.length + 4)
        var i = 0
        while (i < unit.length) {
            if (unit[i] == '^') {
                i++
                // Consume digits and +/- as superscript
                while (i < unit.length && (unit[i].isDigit() || unit[i] == '+' || unit[i] == '-')) {
                    sb.append(supChars[unit[i]] ?: unit[i])
                    i++
                }
            } else {
                val start = i
                while (i < unit.length && unit[i] != '^') i++
                val seg = unit.substring(start, i)
                sb.append(formatNeutralFormulaVariants(seg).firstOrNull() ?: seg)
            }
        }
        return sb.toString()
    }

    private fun formatNeutralFormulaVariants(raw: String): List<String> {
        if (raw.isEmpty()) return emptyList()
        // Separate leading stoichiometric coefficient digits (e.g. `2h2o` -> coeff="2", rest="h2o")
        var idx = 0
        while (idx < raw.length && raw[idx].isDigit()) idx++
        val coeff = raw.substring(0, idx)
        val body = raw.substring(idx)
        if (body.isEmpty()) return listOf(coeff)

        // If user already used mixed uppercase (like `CoCl2` or `COCl2`), preserve their element boundaries!
        val hasExplicitUpper = body.any { it.isUpperCase() }
        if (hasExplicitUpper) {
            val sb = StringBuilder(raw.length + 4).append(coeff)
            for (ch in body) {
                sb.append(if (ch.isDigit()) (subDigits[ch] ?: ch) else ch)
            }
            return listOf(sb.toString())
        }

        // Tokenize lowercase letters & punctuation/digits into chunks; run DP element capitalization on each alpha run
        val primary = StringBuilder(raw.length + 4).append(coeff)
        val alternate = StringBuilder(raw.length + 4).append(coeff)
        var hasAlt = false

        var p = 0
        while (p < body.length) {
            val ch = body[p]
            when {
                ch.isLetter() -> {
                    val start = p
                    while (p < body.length && body[p].isLetter()) p++
                    val alphaRun = body.substring(start, p).lowercase(Locale.ROOT)
                    val splits = segmentElementsTop2(alphaRun)
                    val first = splits.firstOrNull() ?: alphaRun.uppercase(Locale.ROOT)
                    primary.append(first)
                    if (splits.size > 1) {
                        alternate.append(splits[1])
                        hasAlt = true
                    } else {
                        alternate.append(first)
                    }
                }
                ch.isDigit() -> {
                    val sub = subDigits[ch] ?: ch
                    primary.append(sub)
                    alternate.append(sub)
                    p++
                }
                else -> {
                    primary.append(ch)
                    alternate.append(ch)
                    p++
                }
            }
        }

        val res = ArrayList<String>(2)
        res.add(primary.toString())
        if (hasAlt) {
            val altStr = alternate.toString()
            if (altStr != res[0]) res.add(altStr)
        }
        return res
    }

    /**
     * Top-2 DP segmentation of a lowercase letter run into valid IUPAC element symbols.
     * Example: "cocl" -> ["COCl", "CoCl"]; "fe" -> ["Fe"]; "naoh" -> ["NaOH"]; "ch" -> ["CH"].
     */
    private fun segmentElementsTop2(run: String): List<String> {
        val n = run.length
        if (n == 0) return emptyList()
        // dp[i] holds up to 2 best (score, formattedString) pairs for run[0 until i]
        val dp = Array<MutableList<Pair<Int, String>>>(n + 1) { ArrayList(3) }
        dp[0].add(0 to "")

        for (i in 0 until n) {
            if (dp[i].isEmpty()) continue
            // Try 1-letter element
            val oneKey = run.substring(i, i + 1)
            val oneElem = elementTable[oneKey]
            val oneSym = oneElem?.first ?: oneKey.uppercase(Locale.ROOT)
            val oneScore = oneElem?.second ?: -60 // penalty for non-element single letter
            for ((sc, str) in dp[i]) {
                insertTop2(dp[i + 1], sc + oneScore to (str + oneSym))
            }
            // Try 2-letter element
            if (i + 2 <= n) {
                val twoKey = run.substring(i, i + 2)
                val twoElem = elementTable[twoKey]
                if (twoElem != null) {
                    for ((sc, str) in dp[i]) {
                        insertTop2(dp[i + 2], sc + twoElem.second to (str + twoElem.first))
                    }
                }
            }
        }
        return dp[n].sortedByDescending { it.first }.map { it.second }.distinct()
    }

    private fun insertTop2(bucket: MutableList<Pair<Int, String>>, item: Pair<Int, String>) {
        val existingIdx = bucket.indexOfFirst { it.second == item.second }
        if (existingIdx >= 0) {
            if (item.first > bucket[existingIdx].first) bucket[existingIdx] = item
            return
        }
        bucket.add(item)
        if (bucket.size > 2) {
            bucket.sortByDescending { it.first }
            while (bucket.size > 2) bucket.removeAt(bucket.lastIndex)
        }
    }

    private fun countElements(formatted: String): Int =
        formatted.count { it.isUpperCase() }

    private fun toSubscript(s: String): String = buildString(s.length) {
        for (c in s) append(subDigits[c] ?: c)
    }

    private fun toSuperscript(s: String): String = buildString(s.length) {
        for (c in s) append(supChars[c] ?: c)
    }
}
