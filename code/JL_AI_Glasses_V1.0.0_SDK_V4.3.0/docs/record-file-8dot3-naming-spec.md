# 录音文件短文件名（8.3）命名规范

> 适用范围：设备端录音文件在存储介质上的短文件名（8.3 格式）命名。
> 目标：在 8 字节文件名 + 3 字节扩展名的限制下，编码“文件类型”与“创建时间”，
> 且字符集符合 ASCII / UTF-8 规范、可读、可按字典序排序。

## 1. 总体结构

短文件名 = `文件名体(8字节) + "." + 扩展名(3字节)`，`.` 不计入 8/3。

```
[ 文件名体 8 字节 ].[ 扩展名 3 字节 ]
└ 类型 1 ┴ 时间 7 ┘  └ 后缀 3 ┘
```

| 字段 | 长度 | 内容 |
|---|---|---|
| 类型 | 1 字节 | 区分录音类型，见 [§5 类型字节](#5-类型字节) |
| 时间 | 7 字节 | 4 字节时间戳经 base36 编码后的字符串，见 [§3 时间戳编码](#3-时间戳编码) |
| 扩展名 | 3 字节 | 文件类型，如 `REC` / `WAV` / `PCM` |

## 2. 时间戳来源：4 字节时间结构

设备端时间戳为 4 字节（32 bit）位段结构，位序自高位（Bit31）到低位（Bit0）：

| 意义 | 年 | 月 | 日 | 时 | 分 | 秒 |
|---|---|---|---|---|---|---|
| 位置 | Bit31-26 | Bit25-22 | Bit21-17 | Bit16-12 | Bit11-6 | Bit5-0 |
| 长度（bit） | 6 | 4 | 5 | 5 | 6 | 6 |
| 范围 | [2010, 2074]，数值 = 2010 + year | [1, 12] | [1, 31] | [0, 24] | [0, 60] | [0, 60] |

打包为 32 位整数（大端位序，`year_off = year - 2010`）：

```
V = (year_off << 26) | (month << 22) | (day << 17)
  | (hour << 12)    | (minute << 6)  | second
```

示例：`2026-08-27 15:52:53` → `year_off=16, month=8, day=27, hour=15, minute=52, second=53`
→ `0x4236FD35`（十进制 `1,110,900,021`）。

## 3. 时间戳编码：base36

编码链路：

```
4 字节时间戳 V (32 bit)
   │  转十六进制字符串（8 字符，调试/日志用）
   ▼
"4236FD35"
   │  按 base36 重新编码（32 bit 数值 → 7 字符）
   ▼
"0IDEFXX"
```

### 3.1 字符集与定宽

- 进制：**base36**
- 字符集（大写）：`0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ`（`0`~`9` = 0~9，`A`~`Z` = 10~35）
- 定宽：**7 字节**，不足左侧补 `'0'`

### 3.2 容量

| 进制 | 位数 | 可表示最大值 | 能否覆盖 4 字节(2³²) |
|---|---|---|---|
| 十六进制 | 8 | 16⁸ − 1 = 2³² − 1 | ✓ 但需 8 字节，超出剩余 7 字节 |
| **base36** | **7** | 36⁷ − 1 = 78,364,164,095 | ✓ 且正好 7 字节 |
| base36 | 6 | 36⁶ − 1 = 2,176,782,335 | ✗ 溢出（见 [§4](#4-为什么是-7-位而不是-6-位)） |

## 4. 为什么是 7 位而不是 6 位

- 4 字节时间戳是完整 32 bit，其数值范围 `[0, 0xFFFFFFFF]`。
- 6 位 base36 上限 `36⁶ − 1 = 2,176,782,335`，小于 `year_off=32`（2042 年）的
  `32 << 26 = 2,147,483,648`，更小于全字段最大 `0xFF3F7EFB`。
- 最小无损编码位数 = `ceil(32 / log2(36))` = `ceil(6.19)` = **7**。
- 7 位 base36 最大 `78,364,164,095 > 2³² − 1`，完整覆盖 4 字节范围。
- 去掉 1 字节类型后正好剩余 7 字节，故布局天然为 `类型(1) + 时间(7)`，无需序号位。

> 说明：base62（`0-9A-Za-z` 大小写混用）理论上可压到 6 位，但 FAT 8.3 文件名
> 不区分大小写，混用会因 `AbC` 与 `aBC` 判同而互相覆盖，故只取大写 36 字符集，
> 编码位数为 7。

## 5. 类型字节

| 值 | 含义 | 对应现有前缀 | 内部 type |
|---|---|---|---|
| `L` | 现场录音（Live） | `LREC` | 1 |
| `C` | 通话录音（Call） | `CREC` | 2 |

> 新 8.3 方案用 1 字节取代旧的 4 字节 `LREC` / `CREC` 前缀。

## 6. 命名示例

| 时间 | 时间戳（hex） | base36（7 位） | 现场录音文件名 |
|---|---|---|---|
| 2010-01-01 00:00:00 | `0x00420000` | `002KPHC` | `L002KPHC.REC` |
| 2026-08-27 15:52:53 | `0x4236FD35` | `0IDEFXX` | `L0IDEFXX.REC` |
| 2073-12-31 23:59:59 | `0xFF3F7EFB` | `1YTLNGB` | `L1YTLNGB.REC` |

通话录音将首字节换成 `C`，如 `C0IDEFXX.REC`。

## 7. 编码 / 解码参考实现

### 7.1 C（设备 / 固件侧）

```c
#include <stdint.h>

static const char BASE36_ALPHABET[] = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

/**
 * 4字节时间戳 -> 7位大写base36字符串（定宽，左侧补'0'）。
 * out 缓冲区至少 8 字节（含结尾 '\0'）。
 */
void timestamp_to_base36(uint32_t ts, char *out)
{
    int i;
    for (i = 6; i >= 0; i--) {
        out[i] = BASE36_ALPHABET[ts % 36u];
        ts /= 36u;
    }
    out[7] = '\0';
}

/**
 * 7位base36 -> 4字节时间戳；非法字符或超范围返回 0。
 * 注意：解码中间量必须用 uint64_t，否则末位乘法会溢出 uint32_t。
 */
uint32_t base36_to_timestamp(const char *s)
{
    uint64_t v = 0;
    char c;
    while ((c = *s++) != '\0') {
        uint64_t d;
        if (c >= '0' && c <= '9')       d = (uint64_t)(c - '0');
        else if (c >= 'A' && c <= 'Z')  d = (uint64_t)(c - 'A') + 10u;
        else if (c >= 'a' && c <= 'z')  d = (uint64_t)(c - 'a') + 10u;
        else return 0;                  /* 非法字符 */
        v = v * 36u + d;
        if (v > 0xFFFFFFFFu) return 0;  /* 超出4字节时间戳范围 */
    }
    return (uint32_t)v;
}
```

### 7.2 Kotlin（App 侧）

```kotlin
private val BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

// 4字节时间戳(0..0xFFFFFFFF) -> 7位大写base36
fun encodeTimestamp36(value: Long): String {
    require(value in 0..0xFFFFFFFFL) { "超出4字节时间戳范围" }
    val chars = CharArray(7)
    var v = value
    for (i in 6 downTo 0) {
        chars[i] = BASE36[(v % 36).toInt()]
        v /= 36
    }
    return String(chars)
}

// 7位base36 -> 4字节时间戳；非法字符/超范围返回 -1
fun decodeTimestamp36(s: String): Long {
    var v = 0L
    for (c in s.uppercase()) {
        val d = BASE36.indexOf(c)
        if (d < 0) return -1
        v = v * 36 + d
        if (v > 0xFFFFFFFFL) return -1
    }
    return v
}
```

## 8. 排序与兼容性

1. **字典序即时间序**：固定宽度 + 字符集顺序 `0-9 < A-Z`，字符串比较结果
   与时间戳数值大小一致（时间戳数值随年份单调递增），文件列表可自然按时间排序。
2. **必须全大写（或全小写），禁止混用**：FAT 的 8.3 短文件名不区分大小写、
   但保留大小写。混用 base36 会出现 `0IDEFXX` 与 `0idefxx` 被判为同一文件而
   互相覆盖。统一大写（DOS 8.3 惯例）。
3. **ASCII / UTF-8 合规**：`0-9`（0x30~0x39）与 `A-Z`（0x41~0x5A）均为
   单字节 ASCII（< 0x80），ASCII 是 UTF-8 的子集，不会产生乱码或非法字节。

## 9. 边界与注意事项

1. **解码中间量**：C 侧解码的 `v * 36 + d` 末位乘法会超过 `uint32_t`，
   必须使用 `uint64_t`，解码完成后校验 `≤ 0xFFFFFFFF` 再转回 `uint32_t`。
2. **同秒唯一性**：时间字段粒度到秒；同一秒内同一类型产生多条录音会重名。
   若产品需要，可将扩展名或类型字节复用做区分，或在写入时做冲突检测。
3. **年字段上限**：year 字段 6 bit，`year_off ∈ [0, 63]`，对应 2010–2073
   （表中 2074 为 2010+63 之外的上界描述，实际可编码最大为 2073）。
4. **解析容错**：App 侧解析非法字符、长度不足或超范围时返回 -1，不参与
   正常流程，避免崩溃。

## 10. 测试结果示例

### 10.1 测试代码（C，可直接编译运行）

```c
#include <stdio.h>
#include <stdint.h>

static const char BASE36_ALPHABET[] = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

void timestamp_to_base36(uint32_t ts, char *out)
{
    int i;
    for (i = 6; i >= 0; i--) {
        out[i] = BASE36_ALPHABET[ts % 36u];
        ts /= 36u;
    }
    out[7] = '\0';
}

uint32_t base36_to_timestamp(const char *s)
{
    uint64_t v = 0;
    char c;
    while ((c = *s++) != '\0') {
        uint64_t d;
        if (c >= '0' && c <= '9')       d = (uint64_t)(c - '0');
        else if (c >= 'A' && c <= 'Z')  d = (uint64_t)(c - 'A') + 10u;
        else if (c >= 'a' && c <= 'z')  d = (uint64_t)(c - 'a') + 10u;
        else return 0;
        v = v * 36u + d;
        if (v > 0xFFFFFFFFu) return 0;
    }
    return (uint32_t)v;
}

/* 按位段打包 4 字节时间戳：year_off = year - 2010 */
static uint32_t pack_ts(uint32_t year_off, uint32_t month, uint32_t day,
                        uint32_t hour, uint32_t minute, uint32_t second)
{
    return (year_off << 26) | (month << 22) | (day << 17)
         | (hour << 12)    | (minute << 6) | second;
}

static void test(const char *label, uint32_t ts)
{
    char buf[8];
    timestamp_to_base36(ts, buf);
    uint32_t back = base36_to_timestamp(buf);
    printf("%-22s ts=0x%08X -> %-7s -> 0x%08X %s\n",
           label, ts, buf, back, (ts == back) ? "OK" : "FAIL");
}

int main(void)
{
    test("2010-01-01 00:00:00", pack_ts(0, 1, 1, 0, 0, 0));
    test("2026-08-27 15:52:53", 0x4236FD35u);
    test("2073-12-31 23:59:59", pack_ts(63, 12, 31, 23, 59, 59));
    test("最大值 0xFFFFFFFF", 0xFFFFFFFFu);
    printf("非法字符 \"0IDEF!X\" = %u\n", base36_to_timestamp("0IDEF!X"));
    printf("小写兼容 \"0idefxx\" = 0x%X\n", base36_to_timestamp("0idefxx"));
    return 0;
}
```

### 10.2 预期输出

```
2010-01-01 00:00:00   ts=0x00420000 -> 002KPHC -> 0x00420000 OK
2026-08-27 15:52:53   ts=0x4236FD35 -> 0IDEFXX -> 0x4236FD35 OK
2073-12-31 23:59:59   ts=0xFF3F7EFB -> 1YTLNGB -> 0xFF3F7EFB OK
最大值 0xFFFFFFFF     ts=0xFFFFFFFF -> 1Z141Z3 -> 0xFFFFFFFF OK
非法字符 "0IDEF!X" = 0
小写兼容 "0idefxx" = 0x4236FD35
```

### 10.3 测试用例覆盖清单

| # | 用例 | 输入 | 期望输出 | 验证点 |
|---|---|---|---|---|
| 1 | 起始年 | `pack(0,1,1,0,0,0)` | `002KPHC` | 年份下限 + 定宽补零 |
| 2 | 当前日期 | `0x4236FD35` | `0IDEFXX` | 常规值（2026-08-27） |
| 3 | 最大年份 | `pack(63,12,31,23,59,59)` | `1YTLNGB` | 年份上限 2073 |
| 4 | 全字段最大 | `0xFFFFFFFF` | `1Z141Z3` | 2³²−1 无溢出 |
| 5 | 往返一致 | 上述全部 | `input == back` | round-trip 无损 |
| 6 | 非法字符 | `0IDEF!X` | `0` | 容错，不崩溃 |
| 7 | 大小写兼容 | `0idefxx` | `0x4236FD35` | 解码忽略大小写 |

### 10.4 完整文件名拼装示例

```c
#include <stdio.h>
#include <string.h>
#include <stdint.h>

/* 类型字节：现场录音 'L' / 通话录音 'C' */
static void build_filename(char type, uint32_t ts, char *out)
{
    char time36[8];
    timestamp_to_base36(ts, time36);
    out[0] = type;
    memcpy(out + 1, time36, 7);
    out[8] = '\0';
}

/* 输出：L0IDEFXX.REC / C0IDEFXX.REC */
char name[9];
build_filename('L', 0x4236FD35u, name);
printf("%s.REC\n", name);   /* L0IDEFXX.REC */
```
