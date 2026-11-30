package core

import (
	"context"
	"errors"
	"slices"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/metacubex/mihomo/common/utils"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel"
)

var requestObservationEpoch atomic.Uint64

func currentRequestObservationToken() uint64 {
	if !isRunning.Load() || !hasEventListener() {
		return 0
	}
	return requestObservationEpoch.Load()
}

type failedRequest struct {
	token       uint64
	ID          string                `json:"id"`
	Metadata    *C.Metadata           `json:"metadata"`
	Start       time.Time             `json:"start"`
	Rule        string                `json:"rule"`
	RulePayload string                `json:"rulePayload"`
	Target      string                `json:"attemptedTarget,omitempty"`
	Failure     string                `json:"failure"`
	Failed      bool                  `json:"failed"`
	Closed      bool                  `json:"closed"`
	Observation *C.RequestObservation `json:"observation,omitempty"`
}

func reportDialFailure(token uint64, metadata *C.Metadata, rule C.Rule, proxy C.Proxy, err error, at time.Time) {
	if token == 0 || token != currentRequestObservationToken() || errors.Is(err, context.Canceled) {
		return
	}
	sendMessage(RequestMessage, newFailedRequest(token, metadata, rule, proxy, err, at))
}

func newFailedRequest(token uint64, metadata *C.Metadata, rule C.Rule, proxy C.Proxy, err error, at time.Time) *failedRequest {
	row := &failedRequest{token: token, ID: utils.NewUUIDV4().String(), Metadata: metadata.Clone(),
		Start: at, Failure: dialFailureKind(err), Failed: true, Closed: true, Observation: metadata.RequestObservation}
	// 作者 long：只记录实际交给拨号的策略目标，失败后读取组的当前成员会把另一条链误标为失败原因。
	if proxy != nil {
		row.Target = proxy.Name()
	}
	if rule != nil {
		row.Rule = rule.RuleType().String()
		row.RulePayload = rule.Payload()
	}
	return row
}

func currentRequestMessages(messages []Message, token uint64) []Message {
	return slices.DeleteFunc(messages, func(message Message) bool {
		row, ok := message.Data.(*failedRequest)
		return ok && (token == 0 || row.token != token)
	})
}

func dialFailureKind(err error) string {
	// 作者 long：不把错误原文送进请求事件，远端响应可能包含订阅凭据或 URL 查询串。
	categories := diagnosticErrorCategories(err)
	has := func(keys ...string) bool {
		return slices.ContainsFunc(keys, func(key string) bool { return slices.Contains(categories, key) })
	}
	switch {
	case has("node-dns", "dns-all-failed", "ip-not-found", "no-ip", "ipv6-disabled", "ip-version"):
		return "dns"
	case has("deadline", "timeout", "io-timeout"):
		return "timeout"
	case errors.Is(err, syscall.ECONNREFUSED) || has("refused"):
		return "refused"
	case errors.Is(err, syscall.ENETUNREACH) || errors.Is(err, syscall.EHOSTUNREACH) || has("unreachable"):
		return "unreachable"
	case has("transport-eof", "transport-unexpected-eof"):
		return "handshake"
	default:
		return "other"
	}
}

type runtimeRulesParams struct {
	Scope      string `json:"scope"`
	Generation uint64 `json:"generation"`
	Offset     int    `json:"offset"`
}

func handleGetRuntimeRules(params *runtimeRulesParams) tunnel.RuntimeRulePage {
	return tunnel.RuntimeRules(params.Scope, params.Generation, params.Offset)
}
