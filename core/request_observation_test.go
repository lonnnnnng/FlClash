package core

import (
	"encoding/json"
	"errors"
	"strings"
	"testing"
	"time"

	C "github.com/metacubex/mihomo/constant"
)

func TestFailedRequestIsTerminalRedactedAndEpochScoped(t *testing.T) {
	metadata := &C.Metadata{Host: "safe.fixture"}
	row := newFailedRequest(7, metadata, nil, nil, errors.New("connection refused private-token"), time.Unix(1, 0))
	if row.ID == "" || !row.Closed || row.Failure != "refused" || row.Metadata.Host != metadata.Host {
		t.Fatalf("failed request: %+v", row)
	}
	encoded, err := json.Marshal(row)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(string(encoded), "private-token") || strings.Contains(string(encoded), "connection refused") {
		t.Fatalf("raw error leaked: %s", encoded)
	}
	old := Message{Type: RequestMessage, Data: row}
	if got := currentRequestMessages([]Message{old}, 0); len(got) != 0 {
		t.Fatalf("stale event survived disabled observation: %+v", got)
	}
	if got := currentRequestMessages([]Message{old}, 7); len(got) != 1 {
		t.Fatal("current request was dropped")
	}
	if classOfMessage(old) != priorityMessageClass {
		t.Fatal("terminal dial failure is still in the evictable success-request queue")
	}
}

func TestRequestObservationTokenOnlyExistsForRunningListener(t *testing.T) {
	if token := currentRequestObservationToken(); token != 0 {
		t.Fatalf("unexpected token without core/listener: %d", token)
	}
	metadata := &C.Metadata{RequestObservation: &C.RequestObservation{DNS: []C.RequestDNSLookup{{Domain: "fixture.test", Type: "A", Initiator: "rule", Status: "NOERROR"}}}}
	row := newFailedRequest(3, metadata, nil, nil, errors.New("timeout"), time.Unix(2, 0))
	if row.Observation == nil || len(row.Observation.DNS) != 1 || row.Observation.DNS[0].Domain != "fixture.test" {
		t.Fatalf("DNS request observation missing: %+v", row.Observation)
	}
}
