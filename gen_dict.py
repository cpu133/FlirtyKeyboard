#!/usr/bin/env python3
# 生成 assets/pinyin_dict.json：音节 -> 按频率排序的候选字
import json
from pypinyin import pinyin, Style

# 常见汉字，按大致使用频率排序
CHARS = (
    "的一不了是在人我他有这时来以和上大也为中子到说就们出也要你于会可对生能而过里后自"
    "那得着之还如事都被作好都多没把那里已学们主发年会动分定成回所公起里得进下天过去又"
    "看与小想状然明种声美意向只两无情出它长从方如前所本经头行因应其以开使已由正还并多"
    "最外男现间所与或新样次别该但如已并此第都常很门问被但并此第都常很门问被并此第都常"
    "我不你他她它是一了不有着这以为大对中上下来们到说时要去出会可后多如然年家好手日得"
    "应该地生发会人们明种声美向只两无情从方前本经头行因应其开使已由正还并最外现间或新"
    "样次别该但常很门问被第都自又看小想状明意两无"
)

chars = []
seen = set()
for c in CHARS:
    if c not in seen and '\u4e00' <= c <= '\u9fff':
        seen.add(c)
        chars.append(c)

# 补充常见字
extra = "国城市省县镇村道街路学校医院公司场站桥河山江湖海湖泉溪岛屿平原野林田地土水火风雷电气光影色红黄蓝绿白黑紫粉灰棕金银铜铁石砂尘雾霜雪雨云雾晴阴暗光明亮暗暖凉冷热温冻冰融乾枯荣生死存亡胖瘦高矮矮肥瘦快慢早晚新旧好坏善恶美丑香臭甜苦酸辣咸淡真假对错是非曲直难易繁简简繁忙闲静闹清浊浓淡稀密疏朗幽暗显隐"
for c in extra:
    if c not in seen:
        seen.add(c); chars.append(c)

dict_ = {}
for c in chars:
    py = pinyin(c, style=Style.NORMAL, strict=False)
    if not py or not py[0]:
        continue
    syl = py[0][0]
    dict_.setdefault(syl, "")
    if c not in dict_[syl]:
        dict_[syl] += c

with open("/root/workspace/FlirtyKeyboard/app/src/main/assets/pinyin_dict.json", "w", encoding="utf-8") as f:
    json.dump(dict_, f, ensure_ascii=False)
print("syllables:", len(dict_), "chars:", len(chars))