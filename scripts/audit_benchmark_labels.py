#!/usr/bin/env python3
"""Automated label quality auditor for ChisaKey Chinese IME benchmark JSONL datasets.

Pure Python 3.12 stdlib only — zero dependency on `app/src/main/assets/` or any
ChisaKey internal lexicon. Checks:
  1. Schema validity & input character hygiene.
  2. Standard Mandarin Pinyin syllable legality (415 official syllables) via exact DP
     segmentation aligned to target character length (for full, mixed, initials, trunc).
  3. High-frequency polyphone mislabeling in context (长, 行, 重, 还, 乐, 调, 为, 得,
     着, 都, 了, 传, 和, 的, 差) across both full-pinyin and initial-abbreviation cases.

Also exposes `clean_readings(gold, readings)` so `build_benchmark_corpus.py` can
deterministically correct known upstream auto-G2P polyphone bugs when compiling
`blind_v2.jsonl`.

Usage:
  py scripts/audit_benchmark_labels.py benchmark/datasets/blind_v2.jsonl
  py scripts/audit_benchmark_labels.py benchmark/datasets/blind_v1.jsonl --max-report 30
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path

# Standard Mandarin Pinyin syllable inventory (415 syllables, ü normalized as v for n/l).
VALID_PINYIN_SYLLABLES: frozenset[str] = frozenset({
    "a", "ai", "an", "ang", "ao",
    "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi", "bian", "biao", "bie", "bin", "bing", "bo", "bu",
    "ca", "cai", "can", "cang", "cao", "ce", "cen", "ceng", "cha", "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou", "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu", "cuan", "cui", "cun", "cuo",
    "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng", "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du", "duan", "dui", "dun", "duo",
    "e", "ei", "en", "eng", "er",
    "fa", "fan", "fang", "fei", "fen", "feng", "fo", "fou", "fu",
    "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng", "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
    "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng", "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
    "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong", "jiu", "ju", "juan", "jue", "jun",
    "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng", "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
    "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li", "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long", "lou", "lu", "luan", "lue", "lun", "luo", "lv", "lve",
    "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng", "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
    "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng", "ng", "ni", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou", "nu", "nuan", "nue", "nun", "nuo", "nv", "nve",
    "o", "ou",
    "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
    "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong", "qiu", "qu", "quan", "que", "qun",
    "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou", "ru", "rua", "ruan", "rui", "run", "ruo",
    "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou", "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su", "suan", "sui", "sun", "suo",
    "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti", "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
    "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
    "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong", "xiu", "xu", "xuan", "xue", "xun",
    "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo", "yong", "you", "yu", "yuan", "yue", "yun",
    "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi", "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo", "zi", "zong", "zou", "zu", "zuan", "zui", "zun", "zuo",
})

VALID_INITIAL_LETTERS: frozenset[str] = frozenset(s[0] for s in VALID_PINYIN_SYLLABLES)
VALID_MIXED_TOKENS: frozenset[str] = VALID_PINYIN_SYLLABLES | VALID_INITIAL_LETTERS | frozenset({"zh", "ch", "sh"})
VALID_STRICT_PREFIXES: frozenset[str] = frozenset(
    s[:k] for s in VALID_PINYIN_SYLLABLES for k in range(1, len(s))
)

CJK_RE = re.compile(r"^[\u4e00-\u9fff]+$")
INPUT_RE = re.compile(r"^[a-z']+$")

INITIALS_CATEGORIES = frozenset({"b4_initials", "b4_fast_initials", "b4_long_initials"})
MIXED_CATEGORIES = frozenset({"b4_mixed", "abbr_mixed"})
TRUNC_CATEGORIES = frozenset({"b4_trunc"})
NOISY_CATEGORIES = frozenset({"b5_typo", "b5_fuzzy", "typo", "fuzzy"})
NOISY_ERROR_TYPES = frozenset({
    "missing_letter", "extra_letter", "wrong_key", "adjacent_swap", "fuzzy_pronunciation",
})


@dataclass(frozen=True)
class PolyphoneRule:
    """Contextual reading constraint: when `phrase` occurs in `expected`, the character at
    `char_offset` inside `phrase` MUST take `expected_reading` (longest matching phrase wins)."""
    char: str
    phrase: str
    char_offset: int
    expected_reading: str


def _make_rules(char: str, reading: str, phrases: list[str]) -> list[PolyphoneRule]:
    out: list[PolyphoneRule] = []
    for p in phrases:
        idx = p.find(char)
        if idx < 0:
            raise ValueError(f"Character {char!r} not in phrase {p!r}")
        out.append(PolyphoneRule(char=char, phrase=p, char_offset=idx, expected_reading=reading))
    return out


# Contextual polyphone rules covering all target polyphones (长, 行, 重, 还, 乐, 调, 为, 得, 着,
# 都, 了, 传, 和, 的, 差). Longer phrases override shorter substrings deterministically.
POLYPHONE_RULES: tuple[PolyphoneRule, ...] = tuple(
    # ── 长: chang vs zhang ──
    _make_rules("长", "chang", [
        "多长时间", "多长", "时长", "片长", "全长", "总长", "长达", "长度", "长短",
        "长效", "长久", "长期", "长远", "长途", "长假", "超长", "长寿", "长城", "长江",
        "长大坡道", "大长腿", "这么长", "那么长", "很长", "太长", "较长", "漫长", "绵长",
        "延长", "拉长", "加长", "擅长", "特长", "专长", "长处", "见长", "长跑", "长焦",
        "长袖", "长裙", "长裤", "长发", "长街", "长廊", "长河", "长夜", "长空", "长风",
        "长征", "长足", "长治久安", "长盛不衰", "长年累月", "长驱直入", "细水长流",
        "取长补短", "扬长避短", "源远流长", "意味深长", "来日方长", "语重心长", "天长地久",
        "狭长", "修长", "冗长", "悠长", "深长", "瘦长", "细长", "扁长", "狭长",
    ])
    + _make_rules("长", "zhang", [
        "船长", "校长", "院长", "局长", "部长", "省长", "市长", "县长", "镇长", "村长",
        "乡长", "站长", "厂长", "所长", "厅长", "处长", "科长", "股长", "班长", "组长",
        "队长", "团长", "师长", "旅长", "军长", "连长", "排长", "营长", "首长", "议长",
        "司长", "社长", "馆长", "台长", "园长", "行长", "族长", "道长", "委员长", "董事长",
        "家长", "长辈", "年长", "长子", "长女", "长兄", "长官", "长老", "学长",
        "增长", "成长", "生长", "长高", "长胖", "长势", "长相", "长进", "助长", "滋长",
        "疯长", "暴长", "猛长", "涨长", "长大成人", "长大了",
    ])
    # ── 行: hang vs xing ──
    + _make_rules("行", "hang", [
        "银行", "行业", "同行", "排行", "行列", "行情", "行家", "行当", "行话", "行距",
        "行首", "行尾", "外行", "内行", "在行", "改行", "转行", "分行", "支行", "总行",
        "商行", "农行", "工行", "建行", "中行", "交行", "招行", "央行", "车行", "琴行",
        "画行", "行长", "太行", "航空行", "各行各业",
    ])
    + _make_rules("行", "xing", [
        "行为", "行政", "执行", "运行", "实行", "进行", "推行", "践行", "履行", "先行",
        "另行", "自行", "可行", "发行", "流行", "通行", "出行", "旅行", "行驶", "行动",
        "行宫", "行医", "行贿", "行骗", "行走", "行人", "行程", "行李", "行车", "行船",
        "行军", "行礼", "行善", "行权", "行文", "行星", "行云", "行踪", "开行", "航行",
        "飞行", "步行", "骑行", "滑行", "潜行", "绕行", "逆行", "并行", "串行", "同行者",
        "就行", "也行", "不行", "还行", "真行", "挺行", "品行", "德行", "操行", "五行",
    ])
    # ── 重: chong vs zhong ──
    + _make_rules("重", "chong", [
        "重庆", "重新", "重复", "重叠", "重逢", "重建", "重构", "重组", "重写", "重演",
        "重申", "重塑", "重现", "重温", "重来", "重做", "重修", "重审", "重查", "重测",
        "重装", "重启", "重开", "重返", "重回", "重拾", "重获", "重燃", "双重", "三重",
        "多重", "卷土重来", "重蹈覆辙", "重整旗鼓",
    ])
    + _make_rules("重", "zhong", [
        "重点", "重大", "重要", "重视", "注重", "着重", "严重", "沉重", "笨重", "繁重",
        "厚重", "隆重", "庄重", "郑重", "稳重", "慎重", "珍重", "保重", "敬重", "尊重",
        "看重", "器重", "体重", "重量", "重心", "重力", "重担", "重任", "重托", "重镇",
        "重灾", "重病", "重伤", "重刑", "重罚", "重税", "重金", "重礼", "重赏", "重用",
        "重工业", "重金属", "轻重", "超重", "负重", "载重", "减重", "增重", "称重", "举重",
        "侧重", "偏重", "重在", "重创",
    ])
    # ── 还: huan vs hai ──
    + _make_rules("还", "huan", [
        "还原", "归还", "偿还", "返还", "退还", "交还", "送还", "还钱", "还债", "还款",
        "还贷", "还本", "还息", "还书", "还手", "还击", "还嘴", "还价", "还礼", "还愿",
        "还乡", "还俗", "还魂", "还阳", "生还", "往还", "随借随还", "有借有还", "讨价还价",
        "衣锦还乡", "奉还", "发还", "缴还",
    ])
    + _make_rules("还", "hai", [
        "还有", "还是", "还要", "还会", "还能", "还可", "还得", "还没", "还不", "还真",
        "还行", "还好", "还算", "还挺", "还蛮", "还很", "还较", "还更", "还再", "还想",
        "还记得", "还知道", "还喜欢", "还不错", "还参演", "还不够", "还不止", "还不如",
        "还以为", "还不是", "还只是", "还算是", "还真是", "还就是",
    ])
    # ── 乐: yue vs le ──
    + _make_rules("乐", "yue", [
        "音乐", "乐团", "乐队", "乐器", "乐曲", "乐谱", "乐章", "乐理", "乐坛", "乐迷",
        "乐手", "乐师", "乐评", "乐感", "乐音", "乐律", "乐府", "乐池", "爱乐",
        "流行乐", "摇滚乐", "交响乐", "古典乐", "轻音乐", "民乐", "管弦乐", "声乐", "器乐",
        "配乐", "奏乐", "礼乐", "弦乐", "吹乐", "打击乐", "民族乐", "电子乐", "爵士乐",
        "纯音乐", "背景乐",
    ])
    + _make_rules("乐", "le", [
        "快乐", "娱乐", "欢乐", "乐园", "乐观", "乐趣", "乐意", "乐于", "乐得", "乐呵",
        "喜乐", "极乐", "享乐", "玩乐", "游乐", "取乐", "逗乐", "作乐", "安乐", "康乐",
        "可乐", "乐多港", "百乐", "长乐", "永乐", "伯乐", "知足常乐", "助人为乐", "自得其乐",
        "何乐不为", "乐此不疲", "乐极生悲", "乐不可支", "乐不思蜀", "乐善好施",
    ])
    # ── 调: diao vs tiao ──
    + _make_rules("调", "diao", [
        "调查", "调度", "调动", "调配", "调拨", "调遣", "调集", "调用", "调取", "调阅",
        "调出", "调入", "调走", "调离", "调任", "调职", "调岗", "调级", "调薪", "调头",
        "调转", "调换", "调包", "声调", "音调", "曲调", "语调", "格调", "情调", "基调",
        "主调", "论调", "腔调", "步调", "单调", "低调", "高调", "老调", "蓝调", "大调",
        "小调", "降调", "升调", "变调", "跑调", "走调", "定调", "强调", "抽调", "借调",
        "选调", "征调", "外调", "内调", "民调", "色调", "灰调", "冷调", "暖调",
    ])
    + _make_rules("调", "tiao", [
        "调整", "协调", "调节", "调控", "调解", "调停", "调和", "调剂", "调理", "调养",
        "调治", "调护", "调教", "调训", "调校", "调试", "调优", "调参", "调音", "调频",
        "调幅", "调光", "调温", "调速", "调压", "调湿", "调色", "调味", "调料", "调酒",
        "调茶", "调羹", "调皮", "调戏", "调侃", "调笑", "调情", "空调", "微调", "特调",
        "失调", "不调", "风调雨顺",
    ])
    # ── 得: dei vs de ──
    + _make_rules("得", "dei", [
        "我得", "你得", "他得", "她得", "咱得", "咱们得", "我们得", "你们得", "他们得",
        "也得", "还得", "真得", "就得", "总得", "偏得", "非得", "必须得", "一定得", "肯定得",
        "得游玩", "得赶紧", "得赶快", "得抓紧", "得提前", "得好好", "得去", "得坐", "得陪",
    ])
    + _make_rules("得", "de", [
        "获得", "取得", "不得", "得到", "值得", "记得", "显得", "觉得", "懂得", "舍得",
        "免得", "省得", "懒得", "难得", "乐得", "使得", "认得", "晓得", "识得", "赢得",
        "博得", "夺得", "求得", "心得", "所得", "自得", "得意", "得奖", "得分", "得胜",
        "得力", "得当", "得体", "得法", "得手", "得逞", "得罪", "得病", "得了", "得过",
        "就得了", "他得过", "她得过", "还得过", "也得过", "得以",
        "来得及", "了不得", "怪不得", "恨不得", "巴不得",
    ])
    # ── 着: zhuo vs zhao vs zhe ──
    + _make_rules("着", "zhuo", [
        "着力", "着手", "着眼", "着重", "着意", "着想", "着落", "着陆", "着装", "着色",
        "着墨", "着笔", "执着", "沉着", "附着", "黏着", "粘着", "胶着", "衣着", "土着",
        "不着边际", "不着痕迹", "不着调",
    ])
    + _make_rules("着", "zhao", [
        "着急", "着火", "着慌", "着忙", "着凉", "着魔", "睡着", "点着", "打着火", "犯不着",
        "划不着", "靠不着", "摸不着", "找不着", "睡不着", "吃不着", "看不着", "听不着",
        "高着", "绝着", "妙着", "失着", "一着",
    ])
    + _make_rules("着", "zhe", [
        "来着", "多着呢", "好着呢", "忙着呢", "急着呢", "活着", "拿着", "看着", "听着",
        "说着", "笑着", "哭着", "走着", "坐着", "站着", "躺着", "带着", "背着", "抱着",
        "提着", "拉着", "推着", "开着", "关着", "跟着", "顺着", "沿着", "朝着", "向着",
        "对着", "为着", "趁着", "凭着", "靠着", "借着", "照着", "按着", "随着", "连着",
        "接着", "等着", "试着", "想着", "盼着", "记着",
    ])
    # ── 都: du vs dou ──
    + _make_rules("都", "du", [
        "首都博物馆", "首都宾馆", "首都机场", "首都体育", "北京首都", "首都北京", "国家首都",
        "都市", "大都会", "都城", "都邑", "都督", "成都", "古都", "国都", "京都", "东都",
        "西都", "南都", "北都", "旧都", "新都", "故都", "帝都", "魔都", "陪都", "迁都",
        "建都", "定都", "立都", "花都", "药都", "瓷都", "酒都", "茶都", "贵都",
        "都江堰", "都匀", "都昌", "北京都季", "都季商旅",
    ])
    + _make_rules("都", "dou", [
        "都会把", "都会去", "都会来", "都会有", "都会是", "都会在", "都会说", "都会做",
        "每首都", "首都堪称", "全都", "也都", "还都", "大都", "一直都", "从来都", "向来都",
        "处处都", "人人都", "家家都", "天天都", "年年都", "谁都", "哪都", "啥都", "什么都",
        "都谁", "都有", "都是", "都在", "都要", "都能", "都喜欢", "都看", "都听", "都说",
        "都来", "都去", "都行", "都好", "都对", "都错", "都一样", "都没", "都不", "都拍",
    ])
    # ── 了: liao vs le ──
    + _make_rules("了", "liao", [
        "了解", "了结", "了却", "了断", "了悟", "了然", "了不起", "了不得", "了无", "了事",
        "了账", "了局", "了债", "了愿", "一目了然", "一了百了", "不了了之", "没完没了",
        "私了", "未了", "终了", "受不了", "忍不了", "忘不了", "离不了", "少不了", "免不了",
        "跑不了", "逃不了", "躲不了", "错不了", "差不了", "好不了", "坏不了", "大不了",
        "动不了", "走不了", "去不了", "来不了", "吃不了", "用不了", "干不了", "做不了",
        "看不了", "听不了", "说不了", "办不了", "管不了", "帮不了", "赢不了", "输不了",
    ])
    + _make_rules("了", "le", [
        "带来了", "完成了", "结束了", "开始了", "出现了", "发生了", "实现了", "达到了",
        "超过了", "提高了", "增加了", "减少了", "降低了", "加强了", "改善了", "改变了",
        "形成了", "建立了", "制定了", "发布了", "推出了", "提出了", "发现了", "找到了",
        "看到了", "听到了", "知道了", "明白了", "考考你了", "厉害了", "多大了", "不小了",
        "上市了", "玩累了", "得奖了", "得了", "好了", "坏了", "来了", "去了", "走了",
        "吃了", "看了", "听了", "说了", "笑了", "忘了", "累了", "到了", "过了", "开了",
        "关了", "行了", "算了", "够了", "满了", "空了",
    ])
    + [PolyphoneRule(char="了", phrase="了解了", char_offset=2, expected_reading="le")]
    # ── 传: zhuan vs chuan ──
    + _make_rules("传", "zhuan", [
        "传记", "自传", "小传", "别传", "外传", "内传", "正传", "评传", "列传", "本传",
        "经传", "左传", "水浒传", "封神传", "英雄传", "甄嬛传", "如懿传", "武林外传",
        "名人传", "传略", "作传", "立传",
    ])
    + _make_rules("传", "chuan", [
        "传统", "传承", "传播", "传递", "传达", "传送", "传输", "传导", "传染", "传感",
        "传说", "传闻", "传言", "传谣", "传真", "传票", "传单", "传呼", "传唤", "传讯",
        "传授", "传道", "传教", "传艺", "传代", "传宗", "传世", "传家", "传人", "传神",
        "传情", "传话", "传球", "宣传", "遗传", "流传", "相传", "祖传", "秘传", "失传",
        "口传", "手传", "电传", "网传", "热传", "广传", "谣传", "误传", "盛传", "频传",
    ])
    # ── 和: huo vs he ──
    + _make_rules("和", "huo", [
        "和面", "和泥", "和稀泥", "和弄", "暖和", "软和", "搅和", "掺和", "拌和", "搀和",
        "和药", "和牌",
    ])
    + _make_rules("和", "he", [
        "加热和", "和平", "和谐", "和睦", "和气", "和蔼", "和善", "和顺", "和美", "和煦",
        "温和", "柔和", "缓和", "饱和", "中和", "总和", "之和", "求和", "共和", "附和",
        "应和", "唱和", "调和", "议和", "讲和", "劝和", "言和", "风和日丽", "政通人和",
    ])
    # ── 的: di vs de ──
    + _make_rules("的", "di", [
        "目的地", "标的", "的士", "的确", "的当", "有的放矢", "众矢之的", "一语中的", "无的放矢",
    ])
    # ── 差: chai vs cha ──
    + _make_rules("差", "chai", [
        "出差", "差遣", "差使", "差事", "差役", "邮差", "钦差", "听差", "交差", "当差",
        "办差", "兼差", "美差", "苦差", "肥差",
    ])
    + _make_rules("差", "cha", [
        "差异", "差别", "差距", "差额", "差价", "差率", "差值", "差评", "差错", "偏差",
        "误差", "温差", "时差", "落差", "反差", "色差", "顺差", "逆差", "利差", "汇差",
        "相差", "太差", "很差", "不差", "较差", "极差", "更差", "最差", "差点", "差不多",
    ])
)

# Extra hard invariants: characters with unique toneless reading or strict minority-reading whitelist.
# - 为 is ALWAYS `wei` in toneless Mandarin Pinyin.
# - 和 is `he` unless in a known `huo` compound.
# - 的 is `de` unless in a known `di` compound.
HARD_UNIQUE_READING: dict[str, str] = {
    "为": "wei",
}
STRICT_MINORITY_WHITELIST: dict[tuple[str, str], tuple[str, ...]] = {
    ("和", "huo"): ("和面", "和泥", "和稀泥", "和弄", "暖和", "软和", "搅和", "掺和", "拌和", "搀和", "和药", "和牌"),
    ("的", "di"): ("目的", "标的", "的士", "的确", "的当", "有的放矢", "众矢之的", "一语中的", "无的放矢"),
}

# Pre-index polyphone rules by character, sorted longest-phrase-first so specific rules override general ones.
_RULES_BY_CHAR: dict[str, list[PolyphoneRule]] = {}
for _r in POLYPHONE_RULES:
    _RULES_BY_CHAR.setdefault(_r.char, []).append(_r)
for _ch in _RULES_BY_CHAR:
    _RULES_BY_CHAR[_ch].sort(key=lambda r: (-len(r.phrase), r.phrase))


def expected_reading_at(text: str, pos: int) -> tuple[str | None, str]:
    """Return `(required_reading, reason)` for `text[pos]`, or `(None, '')` if unconstrained."""
    ch = text[pos]
    if ch in HARD_UNIQUE_READING:
        return HARD_UNIQUE_READING[ch], f"unique_reading({ch}={HARD_UNIQUE_READING[ch]})"
    rules = _RULES_BY_CHAR.get(ch)
    if rules:
        for rule in rules:
            start = pos - rule.char_offset
            end = start + len(rule.phrase)
            if start >= 0 and end <= len(text) and text[start:end] == rule.phrase:
                return rule.expected_reading, f"phrase_rule({rule.phrase}->{rule.expected_reading})"
    return None, ""


def normalize_syllable(raw: str) -> str:
    s = raw.strip().lower().replace("ü", "v")
    if s and s[0] in "jqxy" and "v" in s:
        s = s.replace("v", "u")
    return s


def clean_readings(gold: str, readings: list[str]) -> tuple[list[str], list[str]]:
    """Normalizes and fixes known polyphone mislabels in `(gold, readings)`.

    Returns `(cleaned_readings, list_of_fixes_applied)`.
    """
    norm = [normalize_syllable(r) for r in readings]
    if len(gold) != len(norm):
        return norm, []
    fixes: list[str] = []
    for i, ch in enumerate(gold):
        cur = norm[i]
        req, reason = expected_reading_at(gold, i)
        if req is not None and cur != req:
            norm[i] = req
            fixes.append(f"{gold}[{i}]={ch}: {cur}->{req} ({reason})")
            continue
        wl = STRICT_MINORITY_WHITELIST.get((ch, cur))
        if wl is not None:
            # Verify whether any whitelisted compound covers position `i`.
            covered = False
            for phrase in wl:
                idx = phrase.find(ch)
                while idx >= 0:
                    st = i - idx
                    ed = st + len(phrase)
                    if st >= 0 and ed <= len(gold) and gold[st:ed] == phrase:
                        covered = True
                        break
                    idx = phrase.find(ch, idx + 1)
                if covered:
                    break
            if not covered:
                default_r = "he" if ch == "和" else "de"
                norm[i] = default_r
                fixes.append(f"{gold}[{i}]={ch}: {cur}->{default_r} (minority_whitelist)")
    return norm, fixes


def segment_exact_length(
    raw_input: str,
    target_len: int,
    token_set: frozenset[str] = VALID_PINYIN_SYLLABLES,
    allow_last_prefix: bool = False,
    max_solutions: int = 32,
) -> list[list[str]]:
    """Finds all segmentations of `raw_input` (respecting `'` boundaries) into exactly
    `target_len` tokens from `token_set` (optionally allowing the last token to be a strict prefix)."""
    parts = [p for p in raw_input.lower().split("'") if p]
    if not parts or target_len <= 0:
        return []

    # Build character string + hard boundary indices where segments may not cross.
    clean = "".join(parts)
    hard_bounds: set[int] = set()
    acc = 0
    for p in parts[:-1]:
        acc += len(p)
        hard_bounds.add(acc)
    n = len(clean)

    # Memoized reachability: can clean[pos:] be segmented into `rem` tokens?
    memo: dict[tuple[int, int], bool] = {}

    def can_reach(pos: int, rem: int) -> bool:
        key = (pos, rem)
        if key in memo:
            return memo[key]
        if rem == 0:
            res = pos == n
            memo[key] = res
            return res
        if pos >= n or (n - pos) < rem:
            memo[key] = False
            return False
        max_tok = min(6, n - pos)
        for length in range(1, max_tok + 1):
            end = pos + length
            # Do not cross hard apostrophe boundary inside a single token.
            if any(b in hard_bounds for b in range(pos + 1, end)):
                break
            tok = clean[pos:end]
            valid = (tok in token_set) or (
                allow_last_prefix and rem == 1 and end == n and tok in VALID_STRICT_PREFIXES
            )
            if valid and can_reach(end, rem - 1):
                memo[key] = True
                return True
        memo[key] = False
        return False

    if not can_reach(0, target_len):
        return []

    solutions: list[list[str]] = []

    def dfs(pos: int, rem: int, path: list[str]) -> None:
        if len(solutions) >= max_solutions:
            return
        if rem == 0:
            if pos == n:
                solutions.append(list(path))
            return
        max_tok = min(6, n - pos)
        for length in range(max_tok, 0, -1):
            end = pos + length
            if any(b in hard_bounds for b in range(pos + 1, end)):
                continue
            tok = clean[pos:end]
            valid = (tok in token_set) or (
                allow_last_prefix and rem == 1 and end == n and tok in VALID_STRICT_PREFIXES
            )
            if valid and can_reach(end, rem - 1):
                path.append(tok)
                dfs(end, rem - 1, path)
                path.pop()

    dfs(0, target_len, [])
    return solutions


@dataclass(frozen=True)
class AuditFinding:
    severity: str  # "ERROR" | "WARN"
    case_id: str
    category: str
    code: str
    input_str: str
    expected: str
    detail: str


def _check_polyphones_on_readings(gold: str, readings: list[str]) -> list[str]:
    issues: list[str] = []
    if len(gold) != len(readings):
        return issues
    for i, ch in enumerate(gold):
        cur = readings[i]
        req, reason = expected_reading_at(gold, i)
        if req is not None and cur != req:
            issues.append(f"char[{i}] '{ch}' labeled '{cur}', expected '{req}' ({reason})")
            continue
        wl = STRICT_MINORITY_WHITELIST.get((ch, cur))
        if wl is not None:
            covered = False
            for phrase in wl:
                idx = phrase.find(ch)
                while idx >= 0:
                    st = i - idx
                    ed = st + len(phrase)
                    if st >= 0 and ed <= len(gold) and gold[st:ed] == phrase:
                        covered = True
                        break
                    idx = phrase.find(ch, idx + 1)
                if covered:
                    break
            if not covered:
                default_r = "he" if ch == "和" else "de"
                issues.append(f"char[{i}] '{ch}' labeled '{cur}', expected '{default_r}' (minority_whitelist)")
    return issues


def _check_polyphones_on_initials(gold: str, initials: str) -> list[str]:
    issues: list[str] = []
    if len(gold) != len(initials):
        return issues
    for i, ch in enumerate(gold):
        cur_init = initials[i]
        req, reason = expected_reading_at(gold, i)
        if req is not None and cur_init != req[0]:
            issues.append(
                f"char[{i}] '{ch}' initial '{cur_init}', expected '{req[0]}' from '{req}' ({reason})"
            )
    return issues


def audit_case(case: dict) -> list[AuditFinding]:
    """Audits a single JSONL benchmark case; returns list of AuditFinding (empty = clean)."""
    findings: list[AuditFinding] = []
    cid = str(case.get("id") or "<missing-id>")
    inp = str(case.get("input") or "").strip().lower()
    exp = str(case.get("expected") or "").strip()
    cat = str(case.get("category") or "uncategorized").strip()
    etype = str(case.get("error_type") or "none").strip()

    if not cid or cid == "<missing-id>" or not inp or not exp:
        findings.append(AuditFinding("ERROR", cid, cat, "schema_missing_field", inp, exp, "Missing id/input/expected"))
        return findings

    if not INPUT_RE.match(inp):
        findings.append(AuditFinding("ERROR", cid, cat, "invalid_input_chars", inp, exp, f"Illegal characters in input: {inp!r}"))
        return findings

    if not CJK_RE.match(exp):
        # Non-CJK targets (e.g. English/mixed) are out of Chinese syllable audit scope.
        return findings

    # Intentionally noisy cases (typo/fuzzy) are validated for character hygiene above only.
    if cat in NOISY_CATEGORIES or etype in NOISY_ERROR_TYPES:
        return findings

    clean_inp = inp.replace("'", "")

    # Pure initial abbreviations
    is_initials = (cat in INITIALS_CATEGORIES) or (
        cat in ("b6_non_cn_guard", "abbr_mixed")
        and len(clean_inp) == len(exp)
        and all(ch in VALID_INITIAL_LETTERS for ch in clean_inp)
        and len(segment_exact_length(inp, len(exp), VALID_PINYIN_SYLLABLES)) == 0
    )
    if is_initials:
        if len(clean_inp) != len(exp):
            findings.append(AuditFinding(
                "ERROR", cid, cat, "invalid_initial_length", inp, exp,
                f"Initial abbr len {len(clean_inp)} != expected len {len(exp)}"
            ))
            return findings
        bad_chars = [ch for ch in clean_inp if ch not in VALID_INITIAL_LETTERS]
        if bad_chars:
            findings.append(AuditFinding(
                "ERROR", cid, cat, "invalid_initial_char", inp, exp,
                f"Illegal initial letters {bad_chars} in {inp!r}"
            ))
            return findings
        for msg in _check_polyphones_on_initials(exp, clean_inp):
            findings.append(AuditFinding("ERROR", cid, cat, "polyphone_mismatch", inp, exp, msg))
        return findings

    # Dangling truncated prefix (last syllable incomplete)
    if cat in TRUNC_CATEGORIES:
        segs = segment_exact_length(inp, len(exp), VALID_PINYIN_SYLLABLES, allow_last_prefix=True)
        if not segs:
            findings.append(AuditFinding(
                "ERROR", cid, cat, "invalid_trunc_prefix", inp, exp,
                f"Cannot segment truncated input {inp!r} into {len(exp)} syllables (last prefix)"
            ))
            return findings
        # Check polyphone rules on prefix syllables (all but potentially truncated last char)
        best_issues = None
        for seg in segs:
            iss = []
            for i in range(len(exp) - 1):
                req, reason = expected_reading_at(exp, i)
                if req is not None and seg[i] != req:
                    iss.append(f"char[{i}] '{exp[i]}' labeled '{seg[i]}', expected '{req}' ({reason})")
            req_last, reason_last = expected_reading_at(exp, len(exp) - 1)
            if req_last is not None and not req_last.startswith(seg[-1]):
                iss.append(f"char[{len(exp)-1}] '{exp[-1]}' prefix '{seg[-1]}' mismatches '{req_last}' ({reason_last})")
            if best_issues is None or len(iss) < len(best_issues):
                best_issues = iss
        for msg in (best_issues or []):
            findings.append(AuditFinding("ERROR", cid, cat, "polyphone_mismatch", inp, exp, msg))
        return findings

    # Mixed initial + full pinyin
    if cat in MIXED_CATEGORIES:
        segs = segment_exact_length(inp, len(exp), VALID_MIXED_TOKENS)
        if not segs:
            findings.append(AuditFinding(
                "ERROR", cid, cat, "invalid_mixed_pinyin", inp, exp,
                f"Cannot segment mixed input {inp!r} into {len(exp)} valid syllables/initials"
            ))
            return findings
        best_issues = None
        for seg in segs:
            iss = []
            for i, ch in enumerate(exp):
                req, reason = expected_reading_at(exp, i)
                if req is not None:
                    tok = seg[i]
                    if len(tok) == 1:
                        if tok != req[0]:
                            iss.append(f"char[{i}] '{ch}' initial '{tok}', expected '{req[0]}' ({reason})")
                    elif tok in ("zh", "ch", "sh"):
                        if not req.startswith(tok):
                            iss.append(f"char[{i}] '{ch}' initial '{tok}', expected prefix of '{req}' ({reason})")
                    elif tok != req:
                        iss.append(f"char[{i}] '{ch}' labeled '{tok}', expected '{req}' ({reason})")
            if best_issues is None or len(iss) < len(best_issues):
                best_issues = iss
        for msg in (best_issues or []):
            findings.append(AuditFinding("ERROR", cid, cat, "polyphone_mismatch", inp, exp, msg))
        return findings

    # Standard full pinyin (Clean Pinyin)
    segs = segment_exact_length(inp, len(exp), VALID_PINYIN_SYLLABLES)
    if not segs:
        findings.append(AuditFinding(
            "ERROR", cid, cat, "invalid_syllable_or_length", inp, exp,
            f"Cannot segment {inp!r} into {len(exp)} valid Mandarin Pinyin syllables"
        ))
        return findings

    # If multiple valid segmentations exist (e.g. xian -> xi+an vs xian), pick the one with fewest issues.
    best_issues: list[str] | None = None
    for seg in segs:
        iss = _check_polyphones_on_readings(exp, seg)
        if best_issues is None or len(iss) < len(best_issues):
            best_issues = iss
            if not best_issues:
                break
    for msg in (best_issues or []):
        findings.append(AuditFinding("ERROR", cid, cat, "polyphone_mismatch", inp, exp, msg))
    return findings


def audit_cases(cases: list[dict]) -> list[AuditFinding]:
    all_findings: list[AuditFinding] = []
    for c in cases:
        all_findings.extend(audit_case(c))
    return all_findings


def load_jsonl(path: Path) -> list[dict]:
    cases: list[dict] = []
    for lineno, raw in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), 1):
        s = raw.strip()
        if not s or s.startswith("#"):
            continue
        try:
            cases.append(json.loads(s))
        except json.JSONDecodeError as exc:
            raise ValueError(f"Invalid JSON at {path}:{lineno}: {exc}") from exc
    return cases


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        reconf = getattr(stream, "reconfigure", None)
        if reconf is not None:
            try:
                reconf(encoding="utf-8", errors="replace")
            except (OSError, ValueError):
                pass

    parser = argparse.ArgumentParser(description="Audit benchmark JSONL dataset for polyphone and syllable label errors.")
    parser.add_argument("dataset", type=Path, help="Path to JSONL benchmark dataset")
    parser.add_argument("--max-report", type=int, default=50, help="Max findings to print (default: 50)")
    parser.add_argument("--json", action="store_true", help="Emit JSON summary to stdout")
    args = parser.parse_args(argv)

    if not args.dataset.is_file():
        print(f"error: dataset not found: {args.dataset}", file=sys.stderr)
        return 2

    cases = load_jsonl(args.dataset)
    findings = audit_cases(cases)
    errors = [f for f in findings if f.severity == "ERROR"]
    warns = [f for f in findings if f.severity != "ERROR"]

    by_code: dict[str, int] = {}
    for f in findings:
        by_code[f.code] = by_code.get(f.code, 0) + 1

    if args.json:
        payload = {
            "dataset": str(args.dataset),
            "total_cases": len(cases),
            "error_count": len(errors),
            "warning_count": len(warns),
            "by_code": by_code,
            "findings": [
                {
                    "severity": f.severity,
                    "id": f.case_id,
                    "category": f.category,
                    "code": f.code,
                    "input": f.input_str,
                    "expected": f.expected,
                    "detail": f.detail,
                }
                for f in findings[: args.max_report]
            ],
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(f"Label Audit: {args.dataset}")
        print(f"  total_cases  : {len(cases)}")
        print(f"  severe_errors: {len(errors)}")
        print(f"  warnings     : {len(warns)}")
        if by_code:
            print("  breakdown    : " + ", ".join(f"{k}={v}" for k, v in sorted(by_code.items())))
        if findings:
            print(f"\nShowing first {min(len(findings), args.max_report)} of {len(findings)} findings:")
            for f in findings[: args.max_report]:
                print(f"  [{f.severity}] {f.case_id} ({f.category}) {f.code}: {f.input_str!r} -> {f.expected!r} | {f.detail}")
        else:
            print("  PASS: 0 severe label errors detected.")

    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())
