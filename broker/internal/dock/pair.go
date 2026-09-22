package dock

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"crypto/subtle"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"
)

var ErrPair = errors.New("pairing unavailable")

type Invitation struct {
	Version int    `json:"v"`
	URL     string `json:"url"`
	Pin     string `json:"pin"`
	ID      string `json:"id"`
	Secret  string `json:"secret"`
	Expires int64  `json:"expires"`
}
type PairRequest struct {
	ID        string `json:"id"`
	Secret    string `json:"secret"`
	PublicKey string `json:"publicKey"`
	Name      string `json:"name"`
	Signature string `json:"signature"`
}
type PairResult struct {
	State       string `json:"state"`
	Code        string `json:"code,omitempty"`
	Certificate []byte `json:"certificate,omitempty"`
	CA          []byte `json:"ca,omitempty"`
}
type Pairing struct {
	mu       sync.Mutex
	identity *Identity
	now      func() time.Time
	invite   *Invitation
	request  *PairRequest
	result   PairResult
	claimed  bool
}

func NewPairing(i *Identity) *Pairing { return &Pairing{identity: i, now: time.Now} }
func (p *Pairing) Open(url string) Invitation {
	p.mu.Lock()
	defer p.mu.Unlock()
	v := Invitation{1, url, p.identity.Pin(), Random(16), Random(32), p.now().Add(2 * time.Minute).Unix()}
	p.invite = &v
	p.request = nil
	p.result = PairResult{}
	p.claimed = false
	return v
}
func (p *Pairing) Cancel() {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.invite = nil
	p.request = nil
	p.result = PairResult{}
	p.claimed = false
}
func Transcript(pin string, r PairRequest) string {
	return strings.Join([]string{"codex-dock-pair-v1", pin, r.ID, r.Secret, r.PublicKey, r.Name}, "\n")
}
func (p *Pairing) valid(r PairRequest) bool {
	return p.invite != nil && p.now().Unix() < p.invite.Expires && r.ID == p.invite.ID && subtle.ConstantTimeCompare([]byte(r.Secret), []byte(p.invite.Secret)) == 1
}
func (p *Pairing) Request(r PairRequest) (PairResult, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if !p.valid(r) || len(r.Name) == 0 || len(r.Name) > 80 || strings.ContainsAny(r.Name, "\r\n") || len(r.PublicKey) > 256 || len(r.Signature) > 256 {
		return PairResult{}, ErrPair
	}
	pubDER, e := base64.StdEncoding.DecodeString(r.PublicKey)
	if e != nil {
		return PairResult{}, ErrPair
	}
	key, e := x509.ParsePKIXPublicKey(pubDER)
	if e != nil {
		return PairResult{}, ErrPair
	}
	pub, ok := key.(*ecdsa.PublicKey)
	if !ok || pub.Curve != elliptic.P256() {
		return PairResult{}, ErrPair
	}
	sig, e := base64.StdEncoding.DecodeString(r.Signature)
	h := sha256.Sum256([]byte(Transcript(p.invite.Pin, r)))
	if e != nil || !ecdsa.VerifyASN1(pub, h[:], sig) {
		return PairResult{}, ErrPair
	}
	if p.claimed {
		if p.request == nil || p.request.PublicKey != r.PublicKey || p.request.Name != r.Name {
			return PairResult{}, ErrPair
		}
		return p.result, nil
	}
	p.claimed = true
	p.request = &r
	code := strings.ToUpper(hex.EncodeToString(h[:6]))
	p.result = PairResult{State: "pending", Code: code[:4] + "-" + code[4:8] + "-" + code[8:]}
	return p.result, nil
}
func (p *Pairing) Pending() (string, string) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.invite == nil || p.now().Unix() >= p.invite.Expires || p.request == nil || p.result.State != "pending" {
		return "", ""
	}
	return p.request.Name, p.result.Code
}
func (p *Pairing) Approve(code string) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.invite == nil || p.request == nil || !p.valid(*p.request) || p.result.State != "pending" || subtle.ConstantTimeCompare([]byte(code), []byte(p.result.Code)) != 1 {
		return ErrPair
	}
	der, _ := base64.StdEncoding.DecodeString(p.request.PublicKey)
	pub, e := x509.ParsePKIXPublicKey(der)
	if e != nil {
		return ErrPair
	}
	d, e := p.identity.Issue(pub.(*ecdsa.PublicKey), p.request.Name)
	if e != nil {
		return fmt.Errorf("registration failed: %w", e)
	}
	p.result = PairResult{State: "approved", Certificate: d.Certificate, CA: p.identity.Certificate}
	return nil
}
