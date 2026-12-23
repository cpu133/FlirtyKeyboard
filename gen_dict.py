#!/usr/bin/env python3
"""
一键同步开源词库脚本（仅依赖 Python 3 标准库）：
- 从 iDvel/rime-ice 拉取 8105.dict.yaml + base.dict.yaml + ext.dict.yaml
- 从 rime/rime-stroke 拉取 stroke.dict.yaml
- 合并内置微信口语 / 撩人 / 现代热词并置顶
- 生成紧凑流式词库：
    app/src/main/assets/pinyin_dict.txt
    app/src/main/assets/words.txt
    app/src/main/assets/stroke_dict.txt

用法：
    python gen_dict.py                # 默认同步 Top 50000 高频词
    python gen_dict.py --top 60000    # 自定义词库上限
"""

import argparse
import math
import re
import tempfile
import urllib.request
from collections import defaultdict
from pathlib import Path

ASSETS_DIR = Path(__file__).resolve().parent / "app" / "src" / "main" / "assets"

URLS = {
    "8105.dict.yaml": "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/8105.dict.yaml",
    "base.dict.yaml": "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/base.dict.yaml",
    "ext.dict.yaml": "https://raw.githubusercontent.com/iDvel/rime-ice/main/cn_dicts/ext.dict.yaml",
    "stroke.dict.yaml": "https://raw.githubusercontent.com/rime/rime-stroke/master/stroke.dict.yaml",
    "pinyin_tone_src.txt": "https://raw.githubusercontent.com/mozillazg/pinyin-data/master/pinyin.txt",
}

# 微信日常口语 / 恋爱撩人 / 现代生活热词（合并时自动置顶，可按需追加）
CUSTOM_TOP_WORDS = {
    "nihao": ["你好"],
    "nihaoya": ["你好呀"],
    "zaoan": ["早安"],
    "zaoshanghao": ["早上好"],
    "wanan": ["晚安"],
    "wanshanghao": ["晚上好"],
    "zaima": ["在吗"],
    "zaine": ["在呢"],
    "zaiganma": ["在干嘛"],
    "haode": ["好的"],
    "haoya": ["好呀"],
    "haoba": ["好吧"],
    "haola": ["好啦"],
    "haole": ["好了"],
    "meiwenti": ["没问题"],
    "meishi": ["没事"],
    "meiguanxi": ["没关系"],
    "bukeqi": ["不客气"],
    "buhaoyisi": ["不好意思"],
    "duibuqi": ["对不起"],
    "baoqian": ["抱歉"],
    "xiexie": ["谢谢"],
    "xiexieni": ["谢谢你"],
    "shide": ["是的"],
    "duide": ["对的"],
    "daole": ["到了"],
    "mashang": ["马上"],
    "mashanglai": ["马上来"],
    "zailushang": ["在路上"],
    "daojiale": ["到家了"],
    "huijiale": ["回家了"],
    "dengyixia": ["等一下"],
    "dengni": ["等你"],
    "dengwo": ["等我"],
    "yihuier": ["一会儿"],
    "chabuduo": ["差不多"],
    "suibianni": ["随便你"],
    "doukeyi": ["都可以"],
    "douxing": ["都行"],
    "zenmele": ["怎么了"],
    "zenmeban": ["怎么办"],
    "zhendema": ["真的吗"],
    "shibushi": ["是不是"],
    "youmeiyou": ["有没有"],
    "zhidaole": ["知道了"],
    "shoudaole": ["收到了"],
    "shishi": ["试试"],
    "liaoliao": ["聊聊", "撩撩"],
    "liaotian": ["聊天"],
    "xiangni": ["想你"],
    "xiangnile": ["想你了"],
    "haoxiangni": ["好想你"],
    "xiangjianni": ["想见你"],
    "aini": ["爱你"],
    "woaini": ["我爱你"],
    "xihuanni": ["喜欢你"],
    "woxihuanni": ["我喜欢你"],
    "baobei": ["宝贝"],
    "baobao": ["宝宝", "抱抱"],
    "qinaide": ["亲爱的"],
    "laogong": ["老公"],
    "laopo": ["老婆"],
    "xiaojiejie": ["小姐姐"],
    "xiaogege": ["小哥哥"],
    "xiaokeai": ["小可爱"],
    "qinqin": ["亲亲"],
    "memeda": ["么么哒"],
    "tietie": ["贴贴"],
    "xindong": ["心动"],
    "aimei": ["暧昧"],
    "lache": ["拉扯"],
    "pianai": ["偏爱"],
    "chicu": ["吃醋"],
    "sajiao": ["撒娇"],
    "nianren": ["粘人"],
    "menglijian": ["梦里见"],
    "zaodianshui": ["早点睡"],
    "duohereshui": ["多喝热水"],
    "zhuyianquan": ["注意安全"],
    "xinkule": ["辛苦了"],
    "zhenhaokan": ["真好看"],
    "haokeai": ["好可爱"],
    "taibangle": ["太棒了"],
    "qingxujiazhi": ["情绪价值"],
    "gaoqingshang": ["高情商"],
    "chifan": ["吃饭"],
    "chilema": ["吃了吗"],
    "haochi": ["好吃"],
    "waimai": ["外卖"],
    "naicha": ["奶茶"],
    "kafei": ["咖啡"],
    "huoguo": ["火锅"],
    "shaokao": ["烧烤"],
    "kuaizi": ["筷子"],
    "shaozi": ["勺子"],
    "weixin": ["微信"],
    "zhifubao": ["支付宝"],
    "douyin": ["抖音"],
    "xiaohongshu": ["小红书"],
    "bilibili": ["哔哩哔哩"],
    "meituan": ["美团"],
    "dididache": ["滴滴打车"],
    "pengyouquan": ["朋友圈"],
    "biaoqingbao": ["表情包"],
    "miaohui": ["秒回"],
    "kaopu": ["靠谱"],
    "niubi": ["牛逼"],
    "tangping": ["躺平"],
    "neijuan": ["内卷"],
    "bailan": ["摆烂"],
    "moyu": ["摸鱼"],
    "xiaosiwole": ["笑死我了"],
    "juejuezi": ["绝绝子"],
    "yyds": ["YYDS"],
    "pofang": ["破防"],
    "shangtou": ["上头"],
    "xiatou": ["下头"],
}


def download_all(cache_dir: Path) -> None:
    for name, url in URLS.items():
        dst = cache_dir / name
        print(f"Downloading {name} ...")
        urllib.request.urlretrieve(url, dst)


def parse_rime_yaml(path: Path):
    in_body = False
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.strip() == "...":
            in_body = True
            continue
        if not in_body or not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 2:
            continue
        word = parts[0].strip()
        py_raw = parts[1].strip().lower()
        weight = 0
        if len(parts) >= 3:
            w_str = parts[2].strip().rstrip("%")
            try:
                w_val = float(w_str)
                if w_val > 0:
                    weight = int(round(w_val))
            except ValueError:
                pass
        py = py_raw.replace(" ", "").replace("ü", "v")
        if not word or not py or not re.fullmatch(r"[a-z]+", py):
            continue
        yield word, py, weight


def build_all(cache_dir: Path, top_words: int) -> None:
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)

    # 1. pinyin_dict.txt
    syl_chars = defaultdict(list)
    char_freq = defaultdict(int)
    for word, py, weight in parse_rime_yaml(cache_dir / "8105.dict.yaml"):
        if len(word) != 1 or not ("\u4e00" <= word <= "\u9fff"):
            continue
        syl_chars[py].append((weight, word))
        if weight > char_freq[word]:
            char_freq[word] = weight

    pinyin_lines = []
    unique_chars = set()
    for syl in sorted(syl_chars.keys()):
        items = sorted(syl_chars[syl], key=lambda x: -x[0])
        seen = set()
        chars = []
        for _, ch in items:
            if ch not in seen:
                seen.add(ch)
                chars.append(ch)
                unique_chars.add(ch)
        pinyin_lines.append(f"{syl}:{''.join(chars)}")

    (ASSETS_DIR / "pinyin_dict.txt").write_text("\n".join(pinyin_lines), encoding="utf-8")
    print(f"Generated pinyin_dict.txt: {len(pinyin_lines)} syllables, {len(unique_chars)} unique chars")

    # 2. words.txt：全局 Top 150,000 + 高频 key 每 key Top-20 保底（硬上限 250,000），词长 2-10，量化词频
    word_scores = {}
    bigram_weights = defaultdict(int)
    for fname, bonus in [("base.dict.yaml", 200), ("ext.dict.yaml", 0)]:
        is_base = (fname == "base.dict.yaml")
        for word, py, weight in parse_rime_yaml(cache_dir / fname):
            if len(word) < 2 or len(word) > 10:
                continue
            if not all("\u4e00" <= c <= "\u9fff" for c in word):
                continue
            if is_base:
                raw_w = max(1, weight)
                for a, b in zip(word, word[1:]):
                    bigram_weights[(a, b)] += raw_w
            score = weight + bonus
            key = (py, word)
            if score > word_scores.get(key, -1):
                word_scores[key] = score

    # 按 key 分组并按词频降序
    by_py = defaultdict(list)
    for (py, word), score in word_scores.items():
        by_py[py].append((score, word))
    for lst in by_py.values():
        lst.sort(key=lambda x: -x[0])

    # 全局 Top-N 决定高频 key 集合
    global_top = sorted(word_scores.items(), key=lambda x: -x[1])[:top_words]
    hot_keys = {py for (py, _), _ in global_top}

    def quantize(score):
        return int(round(math.log1p(max(score, 0)) * 1000))

    # 高频 key 每 key 取 Top-20（保底召回），总词条硬上限 250,000（超限按原始权重截断）
    hard_cap = 250000
    selected = []
    for py in hot_keys:
        for score, word in by_py[py][:20]:
            selected.append((score, py, word))
    if len(selected) > hard_cap:
        selected.sort(key=lambda x: -x[0])
        selected = selected[:hard_cap]

    py_to_entries = defaultdict(list)
    for score, py, word in selected:
        py_to_entries[py].append((score, word))
    py_to_entries = {
        py: [(word, quantize(score)) for score, word in sorted(items, key=lambda x: -x[0])]
        for py, items in py_to_entries.items()
    }

    boosted_keys = []
    for py_raw, wlist in CUSTOM_TOP_WORDS.items():
        py = py_raw.lower()
        if not re.fullmatch(r"[a-z]+", py):
            continue
        existing = py_to_entries.get(py, [])
        merged = []
        seen = set()
        for w in wlist:
            if w not in seen:
                seen.add(w)
                merged.append((w, 12000))
        for w, f in existing:
            if w not in seen:
                seen.add(w)
                merged.append((w, f))
        py_to_entries[py] = merged
        boosted_keys.append(py)

    final_lines = []
    emitted = set()
    total_w = 0
    ordered_keys = boosted_keys + sorted(
        (k for k in py_to_entries if k not in boosted_keys),
        key=lambda k: -py_to_entries[k][0][1],
    )
    for py in ordered_keys:
        if py in emitted:
            continue
        emitted.add(py)
        entries = py_to_entries[py]
        total_w += len(entries)
        final_lines.append(f"{py}:" + ",".join(f"{w}#{f}" for w, f in entries))

    (ASSETS_DIR / "words.txt").write_text("\n".join(final_lines), encoding="utf-8")
    print(f"Generated words.txt: {len(final_lines)} keys, {total_w} words (global top {top_words}, per-key top 20)")

    # 2b. 字级 Bigram：直接由带原始权重的 base.dict.yaml 聚合，取 Top 30,000
    top_bigrams = sorted(bigram_weights.items(), key=lambda x: -x[1])[:30000]
    (ASSETS_DIR / "char_bigram.txt").write_text(
        "\n".join(f"{a},{b}:{w}" for (a, b), w in top_bigrams), encoding="utf-8"
    )
    print(f"Generated char_bigram.txt: {len(top_bigrams)} pairs")

    # 2c. 笔画引擎紧凑两字词表（按首字分组、词频降序取前 6，避免客户端重复解析 4MB words.txt）
    two_char_by_first = defaultdict(dict)
    for entries in py_to_entries.values():
        for word, freq in entries:
            if len(word) == 2 and all("\u4e00" <= c <= "\u9fff" for c in word):
                prev = two_char_by_first[word[0]].get(word, -1)
                if freq > prev:
                    two_char_by_first[word[0]][word] = freq
    stroke_word_lines = []
    for ch in sorted(two_char_by_first.keys()):
        top6 = [w for w, _ in sorted(two_char_by_first[ch].items(), key=lambda x: -x[1])[:6]]
        if top6:
            stroke_word_lines.append(f"{ch}:{','.join(top6)}")
    (ASSETS_DIR / "stroke_words.txt").write_text("\n".join(stroke_word_lines), encoding="utf-8")
    print(f"Generated stroke_words.txt: {len(stroke_word_lines)} head chars")

    # 2c. 字频表（8105 单字权重最大值）
    (ASSETS_DIR / "char_freq.txt").write_text(
        "\n".join(f"{ch}:{w}" for ch, w in sorted(char_freq.items(), key=lambda x: -x[1])),
        encoding="utf-8",
    )
    print(f"Generated char_freq.txt: {len(char_freq)} chars")

    # 3. stroke_dict.txt
    map_ch = {"h": "1", "s": "2", "p": "3", "n": "4", "z": "5"}
    stroke_map = {}
    in_body = False
    for line in (cache_dir / "stroke.dict.yaml").read_text(encoding="utf-8").splitlines():
        if line.strip() == "...":
            in_body = True
            continue
        if not in_body or not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 2:
            continue
        ch, raw = parts[0].strip(), parts[1].strip()
        if len(ch) != 1 or not ("\u4e00" <= ch <= "\u9fff"):
            continue
        digits = "".join(map_ch.get(c, "") for c in raw)
        if digits and ch not in stroke_map:
            stroke_map[ch] = digits

    stroke_entries = [(ch, stroke_map[ch], char_freq[ch]) for ch in unique_chars if ch in stroke_map]
    stroke_entries.sort(key=lambda x: -x[2])
    (ASSETS_DIR / "stroke_dict.txt").write_text(
        "\n".join(f"{ch}:{code}" for ch, code, _ in stroke_entries),
        encoding="utf-8",
    )
    print(f"Generated stroke_dict.txt: {len(stroke_entries)} chars")

    # 4. pinyin_tone.txt（多音字声调表：字:读音1,读音2，供展开面板可选注音）
    tone_src = cache_dir / "pinyin_tone_src.txt"
    if tone_src.exists():
        tone_lines = []
        for line in tone_src.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or ":" not in line:
                continue
            code_part, rest = line.split(":", 1)
            code_part = code_part.strip()
            if not code_part.startswith("U+"):
                continue
            try:
                ch = chr(int(code_part[2:], 16))
            except ValueError:
                continue
            if ch not in unique_chars:
                continue
            readings = rest.split("#", 1)[0].strip()
            if readings:
                cleaned = ",".join(r.strip() for r in readings.split(",") if r.strip())
                if cleaned:
                    tone_lines.append(f"{ch}:{cleaned}")
        (ASSETS_DIR / "pinyin_tone.txt").write_text("\n".join(tone_lines), encoding="utf-8")
        print(f"Generated pinyin_tone.txt: {len(tone_lines)} chars")


def main() -> None:
    parser = argparse.ArgumentParser(description="Sync rime-ice & rime-stroke dictionaries")
    parser.add_argument("--top", type=int, default=150000, help="Global hot-word cap; hot keys keep per-key Top-20 (default: 150000)")
    args = parser.parse_args()

    with tempfile.TemporaryDirectory() as tmp:
        cache = Path(tmp)
        download_all(cache)
        build_all(cache, args.top)
    print("Done!")


if __name__ == "__main__":
    main()
