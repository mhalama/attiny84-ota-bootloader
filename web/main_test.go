package main

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func TestPages(t *testing.T) {
	h := routes()
	for _, path := range []string{"/", "/bootloader", "/jak-zacit", "/programator", "/projekty/blikani", "/projekty/senzor", "/aplikace", "/static/logo.svg", "/static/js/htmx.min.js", "/static/js/alpine.min.js"} {
		w := httptest.NewRecorder()
		h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, path, nil))
		if w.Code != http.StatusOK {
			t.Errorf("%s: %d", path, w.Code)
		}
	}
}

func TestReplayRejected(t *testing.T) {
	h := routes()
	post := func(v url.Values) string {
		r := httptest.NewRequest(http.MethodPost, "/projekty/senzor/paket", strings.NewReader(v.Encode()))
		r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w.Body.String()
	}
	if out := post(url.Values{"action": {"send"}, "last_counter": {"64"}, "temp": {"22"}}); !strings.Contains(out, `value="65"`) || !strings.Contains(out, "přijala") {
		t.Error("nová zpráva:", out)
	}
	if out := post(url.Values{"action": {"replay"}, "last_counter": {"65"}}); !strings.Contains(out, "zahodila") {
		t.Error("replay:", out)
	}
}
