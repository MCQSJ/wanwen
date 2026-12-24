#!/usr/bin/env python3
"""生成 tools/eval/corpus_zh_300.jsonl（300 条 · 5 类真实中文输入场景）。
用法: python3 build_corpus_zh_300.py <rime_mint.chars.dict.yaml> <out.jsonl>
"""
import json, sys, unicodedata
from collections import defaultdict

def norm_py(py):
    py = py.strip()
    for a,b in zip('āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜ','aaaaeeeeiiiioooouuuuvvvv'):
        py = py.replace(a,b)
    py = py.replace('ü','v').replace('ń','n').replace('ň','n').replace('ḿ','m')
    py = unicodedata.normalize('NFD', py)
    py = ''.join(c for c in py if not unicodedata.combining(c))
    return py.replace('ü','v').lower()

def load_chars(path):
    best = {}
    with open(path, encoding='utf-8') as f:
        for line in f:
            if not line or line[0] in '#-.' or line.startswith('...'):
                continue
            parts = line.rstrip('\n').split('\t')
            if len(parts) < 2:
                continue
            ch, py = parts[0], parts[1]
            if len(ch) != 1:
                continue
            try: w = int(parts[2]) if len(parts) > 2 and parts[2].strip() else 0
            except ValueError: w = 0
            py = norm_py(py)
            if not py or ch not in best or w > best[ch][1]:
                best[ch] = (py, w)
    return {k:v[0] for k,v in best.items()}

CHARS = load_chars(sys.argv[1]) if len(sys.argv) > 1 else {}
MISSING = set()
def pys(text):
    out=[]
    for ch in text:
        if ch in '，。！？、：；（）()《》“”‘’…—, .!?':
            continue
        if ch in CHARS:
            out.append(CHARS[ch])
        elif ch.isascii() and ch.isalnum():
            out.append(ch.lower())
        else:
            MISSING.add(ch)
    return out

def full(text): return ''.join(pys(text))
def initials(text): return ''.join(p[0] for p in pys(text))
def t9(text):
    table = {}
    for d,letters in [('2','abc'),('3','def'),('4','ghi'),('5','jkl'),('6','mno'),('7','pqrs'),('8','tuv'),('9','wxyz')]:
        for c in letters: table[c]=d
    table['v']='8'
    return ''.join(table.get(c,'') for c in full(text))

ADJ = {
 'q':'w','w':'e','e':'r','r':'t','t':'y','y':'u','u':'i','i':'o','o':'p','p':'o',
 'a':'s','s':'d','d':'f','f':'g','g':'h','h':'j','j':'k','k':'l','l':'k',
 'z':'x','x':'c','c':'v','v':'b','b':'n','n':'m','m':'n',
}
def typo(text, salt=0):
    py = full(text)
    # pick a deterministic letter not at very ends, prefer middle
    positions = [i for i,c in enumerate(py) if c in ADJ]
    i = positions[(len(positions)//2 + salt*3) % len(positions)]
    c = py[i]
    rep = ADJ[c]
    if rep == c: rep = ADJ[ADJ[c]]
    return py[:i] + rep + py[i+1:]

# 1. daily_long 100
subjects = ["我今天","你明天","大家周末","妈妈晚上","朋友下午","我们中午","他昨天","姐姐早上","同事今晚","孩子们放学后"]
preds = ["想去公园散步","打算在家看书","准备去超市买菜","想喝一杯热茶","要去公司开会","决定早点睡觉","想去吃火锅","准备打扫房间","想给家里打电话","打算出门跑步"]
daily = [s+p for s in subjects for p in preds]
assert len(daily)==100 and len(set(daily))==100

# 2. typo 60
typo_phrases = [
 "今天天气","明天见","谢谢你","不好意思","没问题","很高兴认识你","请问一下","怎么回事","什么时候","在哪里",
 "为什么","怎么办","可以吗","好的","知道了","辛苦了","没关系","不客气","欢迎光临","请稍等",
 "马上就好","正在处理","已经完成","快一点","慢一点","小心点","别着急","加油","生日快乐","新年快乐",
 "身体健康","工作顺利","一路平安","注意安全","早点休息","好好吃饭","多喝热水","天气不错","外面下雨","记得带伞",
 "手机没电","稍微等一下","我马上回来","这个多少钱","请问洗手间在哪里","我要一杯咖啡","我们几点出发","路上小心","到了告诉我","我在门口等你",
 "电脑有点卡","文件已经发送","会议改到下午","收到请回复","麻烦帮我看一下","这个方案不错","明天上午开会","今晚一起吃饭","我同意你的看法","请保持联系",
]
assert len(typo_phrases)==60 and len(set(typo_phrases))==60

# 3. phrases 50: 25 abbreviations + 25 full
abbr = ["中国人民","人工智能","机器学习","深度学习","计算机科学","软件工程","开源社区","互联网","大数据","云计算",
        "移动支付","电子商务","在线教育","远程办公","视频会议","智能家居","新能源汽车","图书馆","博物馆","电影院",
        "工作顺利","身体健康","万事如意","心想事成","一路平安"]
assert len(abbr)==25
full_phrases = ["今天天气不错","请问洗手间在哪里","谢谢你帮忙","我们明天见","这个方案很好","请稍等一下","马上就到",
                "最近工作很忙","周末一起吃饭","记得早点休息","外面正在下雨","手机快没电了","文件已经发给你了","会议马上开始",
                "你吃饭了吗","路上注意安全","到了给我打电话","我有件事情想问你","请把窗户关一下","这里的环境很好",
                "我想买一杯咖啡","今天下班比较早","这个问题不难","大家一起加油","祝你生日快乐"]
assert len(full_phrases)==25

# 4. tech/proper 40
tech = ["人工智能","机器学习","深度学习","神经网络","自然语言处理","计算机视觉","操作系统","数据库","编译器","分布式系统",
        "区块链","云计算","容器编排","微服务架构","前端开发","后端开发","安卓开发","中文输入法","开源软件","版本控制",
        "代码审查","持续集成","自动化测试","网络安全","隐私保护","大语言模型","语音识别","知识图谱","量子计算","边缘计算",
        "物联网","虚拟现实","增强现实","数字孪生","程序员","架构师","产品经理","北京","上海","深圳"]
assert len(tech)==40 and len(set(tech))==40

# 5. t9 50
t9_phrases = [
 "你好","今天","明天","天气","怎么样","吃饭","睡觉","工作","学习","电脑","手机","朋友","家里","公司","学校",
 "咖啡","衣服","礼物","时间","地方","问题","办法","喜欢","开心","漂亮","漂亮极了","对不起","没关系","谢谢",
 "请问","知道","不要","可以","需要","准备","开始","结束","完成","出发","回家","一起","现在","马上","已经",
 "最近","非常","觉得","感觉","应该","可能",
]
assert len(t9_phrases)==50 and len(set(t9_phrases))==50

rows=[]
def add(cat, inp, expected, context):
    rows.append({"id": f"{cat}-{len(rows)+1:03d}", "category": cat, "input": inp, "expected": expected, "context": context})

for s in daily:
    add("daily_long", full(s), s, "日常口语长句 · 全拼")
for i,p in enumerate(typo_phrases):
    add("typo_correct", typo(p, i), p, "相邻键手滑纠错 · 单键错拼")
for p in abbr:
    add("phrase_abbrev", initials(p), p, "高频短语 · 简拼")
for p in full_phrases:
    add("phrase_abbrev", full(p), p, "高频短语 · 全拼")
for p in tech:
    add("tech_proper", full(p), p, "科技 / 互联网 / 专有名词 · 全拼")
for p in t9_phrases:
    add("t9_digits", t9(p), p, f"九键数字串 · 编码 {full(p)}")

assert len(rows)==300, len(rows)
if MISSING:
    print("MISSING CHARS:", ''.join(sorted(MISSING)), file=sys.stderr)
    sys.exit(1)
out=sys.argv[2] if len(sys.argv)>2 else 'corpus_zh_300.jsonl'
with open(out,'w',encoding='utf-8') as f:
    for r in rows:
        f.write(json.dumps(r, ensure_ascii=False)+'\n')
from collections import Counter
print(len(rows), Counter(r['category'] for r in rows))
print('sample', rows[0], rows[100], rows[160], rows[210], rows[250], sep='\n')
