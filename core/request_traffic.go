package core

import (
	"sync"
	"time"

	"github.com/metacubex/mihomo/tunnel/statistic"
)

// mihomo announces a connection only as it opens, and has no hook for its
// close; the request list learns the traffic that follows from these reports.
const requestTrafficInterval = time.Second

// A full bulk queue drops a report; a closed request holds its connection only this many retries.
const requestTrafficCloseRetries = 5

// 作者 long：与 Kotlin Bridge 的单事件上限一致；更大批次会在接收端截断，发送成功也不能视为全量交付。
const requestTrafficBatchSize = 256

type RequestTraffic struct {
	Id       string `json:"id"`
	Upload   int64  `json:"upload"`
	Download int64  `json:"download"`
	Closed   bool   `json:"closed,omitempty"`
}

type watchedRequest struct {
	tracker  statistic.Tracker
	upload   int64
	download int64
	// The tracker is announced before the manager stores it, so a request
	// missing from the manager on its first report may still be opening.
	fresh         bool
	closedReports int
}

type requestTrafficWatch struct {
	mu       sync.Mutex
	requests map[string]*watchedRequest
	running  bool
}

var currentRequestTraffic = requestTrafficWatch{
	requests: map[string]*watchedRequest{},
}

func (w *requestTrafficWatch) add(tracker statistic.Tracker) (start bool) {
	info := tracker.Info()
	w.mu.Lock()
	defer w.mu.Unlock()
	w.requests[tracker.ID()] = &watchedRequest{
		tracker:  tracker,
		upload:   info.UploadTotal.Load(),
		download: info.DownloadTotal.Load(),
		fresh:    true,
	}
	start = !w.running
	w.running = true
	return start
}

func (w *requestTrafficWatch) collect(
	isOpen func(id string) bool,
	queue func([]RequestTraffic) (queued bool),
) (watching bool) {
	w.mu.Lock()
	defer w.mu.Unlock()
	var changed []RequestTraffic
	for id, request := range w.requests {
		if request.closedReports > 0 || !request.fresh && !isOpen(id) {
			request.closedReports++
		}
		request.fresh = false
		info := request.tracker.Info()
		upload, download := info.UploadTotal.Load(), info.DownloadTotal.Load()
		// 作者 long：零流量或最后一段流量已经上报的连接也需要关闭终态；沿用有界重投，不能因计数不变直接遗忘。
		closed := request.closedReports > 0
		if closed || upload != request.upload || download != request.download {
			changed = append(changed, RequestTraffic{Id: id, Upload: upload, Download: download, Closed: closed})
		}
	}
	for start := 0; start < len(changed); start += requestTrafficBatchSize {
		batch := changed[start:min(start+requestTrafficBatchSize, len(changed))]
		if !queue(batch) {
			continue
		}
		for _, traffic := range batch {
			request := w.requests[traffic.Id]
			request.upload, request.download = traffic.Upload, traffic.Download
			if traffic.Closed {
				delete(w.requests, traffic.Id)
			}
		}
	}
	for id, request := range w.requests {
		if request.closedReports > requestTrafficCloseRetries {
			delete(w.requests, id)
		}
	}
	w.running = len(w.requests) > 0
	return w.running
}

func (w *requestTrafficWatch) clear() {
	w.mu.Lock()
	defer w.mu.Unlock()
	clear(w.requests)
	w.running = false
}

func watchRequestTraffic(tracker statistic.Tracker) {
	if currentRequestTraffic.add(tracker) {
		go runRequestTrafficWatch()
	}
}

func runRequestTrafficWatch() {
	ticker := time.NewTicker(requestTrafficInterval)
	defer ticker.Stop()
	for range ticker.C {
		if !hasEventListener() {
			currentRequestTraffic.clear()
			return
		}
		watching := currentRequestTraffic.collect(
			func(id string) bool {
				return statistic.DefaultManager.Get(id) != nil
			},
			func(changed []RequestTraffic) bool {
				return sendMessage(RequestTrafficMessage, changed)
			},
		)
		if !watching {
			return
		}
	}
}
