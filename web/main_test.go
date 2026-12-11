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
	for _, path := range []string{"/", "/bootloader", "/jak-zacit", "/programator", "/projekty/blikani", "/projekty/senzor", "/aplikace", "/static/logo.svg", "/static/js/htmx.min.js", "/static/js/alpine.min.js",
		"/en", "/en/bootloader", "/en/getting-started", "/en/first-flash", "/en/projects/blink", "/en/projects/sensor", "/en/app"} {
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
		t.Error("new message:", out)
	}
	if out := post(url.Values{"action": {"replay"}, "last_counter": {"65"}}); !strings.Contains(out, "zahodila") {
		t.Error("replay:", out)
	}
}

// An English page must not contain Czech letters apart from the author's own text.
func TestEnglishPagesHaveNoCzech(t *testing.T) {
	h := routes()
	for _, path := range []string{"/en", "/en/bootloader", "/en/getting-started", "/en/first-flash", "/en/projects/blink", "/en/projects/sensor", "/en/app"} {
		w := httptest.NewRecorder()
		h.ServeHTTP(w, httptest.NewRequest(http.MethodGet, path, nil))
		body := w.Body.String()
		if i := strings.IndexAny(body, "ěščřžýáíéůďťňĚŠČŘŽÝÁÍÉŮ"); i >= 0 {
			t.Errorf("%s: %q", path, body[max(0, i-60):min(len(body), i+40)])
		}
	}
}

func TestEnglishReplayRejected(t *testing.T) {
	r := httptest.NewRequest(http.MethodPost, "/en/projects/sensor/packet", strings.NewReader("action=replay&last_counter=65&last_temp=215"))
	r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	w := httptest.NewRecorder()
	routes().ServeHTTP(w, r)
	if out := w.Body.String(); !strings.Contains(out, "dropped") || !strings.Contains(out, "21.5 °C") {
		t.Error(out)
	}
}
