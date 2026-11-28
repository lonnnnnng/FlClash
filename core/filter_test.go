package core

import (
	"testing"

	"github.com/dlclark/regexp2"
)

func TestValidateFiltersReadsEachBacktickPart(t *testing.T) {
	results := handleValidateFilters([]string{
		"",
		"(?i)港|(?<![a-z])hk(?![a-z])",
		"hk`jp",
		"[a-z-[aeiou]]",
		"(abc",
		"hk`(",
	})
	for i, valid := range []bool{true, true, true, true, false, false} {
		if (results[i] == "") != valid {
			t.Errorf("filter %d: got %q, want valid=%v", i, results[i], valid)
		}
	}
}

func TestValidateFilterPatternsMatchTheirSampleNames(t *testing.T) {
	matches := map[string][]string{
		"Hong Kong":         {"🇭🇰 HK 01", "香港 IPLC", "Hong Kong-02"},
		"Taiwan":            {"🇹🇼 TW", "台湾 家宽", "Taiwan 03"},
		"Japan":             {"JP01", "日本 东京", "Tokyo 2"},
		"Singapore":         {"SG-1", "新加坡", "Singapore"},
		"United States":     {"US 01", "USA", "美国 洛杉矶", "美西"},
		"South Korea":       {"KR 1", "韩国", "South Korea"},
		"United Kingdom":    {"UK-London", "英国", "GB 2"},
		"Remaining Traffic": {"剩余流量：10 GB", "剩餘流量: 1.2 TB", "已用流量 20%", "流量：10G / 100G", "Traffic: 10 GB", "Remaining 1 TB"},
		"Expiry Date":       {"套餐到期：2026-12-31", "过期时间：2026-01-01", "Expire: 2026-12-31", "Expiration 2026-12-31"},
		"Traffic Reset":     {"距离下次重置剩余：12 天", "Next Reset: 12 days"},
		"Website & Notices": {"官网：example.com", "最新网址 example.com", "公告：请更新订阅", "当前套餐：Pro", "Telegram 群组", "TG 频道", "Website: example.com"},
	}
	misses := map[string][]string{
		"Hong Kong":         {"CHKS 1", "Japan 01"},
		"United States":     {"Russia 01", "Australia", "Plus"},
		"United Kingdom":    {"Ukraine 01"},
		"Remaining Traffic": {"香港 01", "US 大带宽", "HK 大流量"},
		"Expiry Date":       {"香港 01", "Japan 01"},
		"Traffic Reset":     {"香港 01", "US Reserved"},
		"Website & Notices": {"香港 01", "US Montgomery", "Taiwan 01"},
	}
	// 作者 long：Kotlin预设由用户管理；固定样例只验证核心regexp2语义，不再读取已删除的Flutter运行源码。
	patterns := map[string]string{
		"Hong Kong":         "(?i)🇭🇰|港|(?<![a-z])hk(?![a-z])|hong\\s*kong",
		"Taiwan":            "(?i)🇹🇼|台湾|台灣|台北|新北|彰化|(?<![a-z])tw(?![a-z])|taiwan",
		"Japan":             "(?i)🇯🇵|日本|东京|東京|大阪|埼玉|(?<![a-z])jp(?![a-z])|japan|tokyo|osaka",
		"Singapore":         "(?i)🇸🇬|新加坡|狮城|獅城|(?<![a-z])sg(?![a-z])|singapore",
		"United States":     "(?i)🇺🇸|美国|美國|美西|美东|美東|洛杉矶|圣何塞|西雅图|硅谷|纽约|(?<![a-z])usa?(?![a-z])|united\\s*states",
		"South Korea":       "(?i)🇰🇷|韩国|韓國|首尔|首爾|(?<![a-z])kr(?![a-z])|korea|seoul",
		"United Kingdom":    "(?i)🇬🇧|英国|英國|伦敦|倫敦|(?<![a-z])(uk|gb)(?![a-z])|united\\s*kingdom|britain|london",
		"Remaining Traffic": "(?i)剩余|剩餘|已用|流量\\s*[:：]|traffic|remaining",
		"Expiry Date":       "(?i)到期|过期|過期|有效期|expir",
		"Traffic Reset":     "(?i)重置|reset",
		"Website & Notices": "(?i)官网|官網|网址|網址|域名|公告|套餐|客服|群组|群組|频道|頻道|website|telegram|(?<![a-z])tg(?![a-z])",
	}
	for name := range matches {
		if _, ok := patterns[name]; !ok {
			t.Errorf("preset %s is missing from test patterns", name)
		}
	}
	for name, pattern := range patterns {
		if _, ok := matches[name]; !ok {
			t.Errorf("preset %s has no sample names here", name)
			continue
		}
		reg, err := regexp2.Compile(pattern, regexp2.None)
		if err != nil {
			t.Errorf("preset %s: %v", name, err)
			continue
		}
		for _, sample := range matches[name] {
			if ok, _ := reg.MatchString(sample); !ok {
				t.Errorf("preset %s misses %q", name, sample)
			}
		}
		for _, sample := range misses[name] {
			if ok, _ := reg.MatchString(sample); ok {
				t.Errorf("preset %s matches %q", name, sample)
			}
		}
	}
}
