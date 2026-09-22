package dock

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math/big"
	"sync"
	"time"
)

type Device struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Certificate []byte `json:"certificate"`
	Revoked     bool   `json:"revoked"`
}
type Identity struct {
	AsyncAnswers map[string]string `json:"asyncAnswers,omitempty"`
	mu           sync.Mutex
	Key          []byte            `json:"key"`
	Certificate  []byte            `json:"certificate"`
	Devices      map[string]Device `json:"devices"`
	persist      func([]byte) error
}

func serial() *big.Int {
	n, e := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if e != nil {
		panic(e)
	}
	return n
}
func Fingerprint(b []byte) string { h := sha256.Sum256(b); return hex.EncodeToString(h[:]) }
func Random(n int) string {
	b := make([]byte, n)
	if _, e := rand.Read(b); e != nil {
		panic(e)
	}
	return base64.RawURLEncoding.EncodeToString(b)
}
func NewIdentity(data []byte, save func([]byte) error) (*Identity, error) {
	i := &Identity{Devices: map[string]Device{}, persist: save}
	if len(data) > 0 {
		if e := json.Unmarshal(data, i); e != nil {
			return nil, errors.New("invalid identity store")
		}
		if i.Devices == nil {
			return nil, errors.New("invalid device store")
		}
		_, e := i.TLS()
		return i, e
	}
	k, e := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if e != nil {
		return nil, e
	}
	i.Key, e = x509.MarshalPKCS8PrivateKey(k)
	if e != nil {
		return nil, e
	}
	now := time.Now()
	t := &x509.Certificate{SerialNumber: serial(), Subject: pkix.Name{CommonName: "Codex Dock"}, NotBefore: now.Add(-5 * time.Minute), NotAfter: now.AddDate(5, 0, 0), IsCA: true, BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign | x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth, x509.ExtKeyUsageClientAuth}, DNSNames: []string{"codex-dock"}}
	i.Certificate, e = x509.CreateCertificate(rand.Reader, t, t, &k.PublicKey, k)
	if e != nil {
		return nil, e
	}
	return i, i.save()
}
func (i *Identity) save() error {
	b, e := json.Marshal(i)
	if e != nil {
		return e
	}
	if i.persist != nil {
		return i.persist(b)
	}
	return nil
}
func (i *Identity) TLS() (tls.Certificate, error) {
	k, e := x509.ParsePKCS8PrivateKey(i.Key)
	if e != nil {
		return tls.Certificate{}, e
	}
	c, e := x509.ParseCertificate(i.Certificate)
	if e != nil {
		return tls.Certificate{}, e
	}
	key, ok := k.(*ecdsa.PrivateKey)
	if !ok || !key.PublicKey.Equal(c.PublicKey) {
		return tls.Certificate{}, errors.New("identity key mismatch")
	}
	return tls.Certificate{Certificate: [][]byte{i.Certificate}, PrivateKey: k, Leaf: c}, nil
}
func (i *Identity) Pin() string {
	c, _ := x509.ParseCertificate(i.Certificate)
	return Fingerprint(c.RawSubjectPublicKeyInfo)
}
func (i *Identity) Issue(pub *ecdsa.PublicKey, name string) (Device, error) {
	i.mu.Lock()
	defer i.mu.Unlock()
	if len(i.Devices) >= 64 {
		return Device{}, errors.New("device limit")
	}
	der, _ := x509.MarshalPKIXPublicKey(pub)
	id := Fingerprint(der)
	if old, ok := i.Devices[id]; ok {
		return old, errors.New("key already registered")
	}
	root, e := i.TLS()
	if e != nil {
		return Device{}, e
	}
	t := &x509.Certificate{SerialNumber: serial(), Subject: pkix.Name{CommonName: id}, NotBefore: time.Now().Add(-time.Minute), NotAfter: time.Now().AddDate(1, 0, 0), KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageClientAuth}, BasicConstraintsValid: true}
	cert, e := x509.CreateCertificate(rand.Reader, t, root.Leaf, pub, root.PrivateKey)
	if e != nil {
		return Device{}, e
	}
	d := Device{ID: id, Name: name, Certificate: cert}
	i.Devices[id] = d
	if e = i.save(); e != nil {
		delete(i.Devices, id)
		return Device{}, e
	}
	return d, nil
}
func (i *Identity) Authorized(cert *x509.Certificate) bool {
	if cert == nil {
		return false
	}
	i.mu.Lock()
	defer i.mu.Unlock()
	d, ok := i.Devices[Fingerprint(cert.RawSubjectPublicKeyInfo)]
	return ok && !d.Revoked && Fingerprint(cert.Raw) == Fingerprint(d.Certificate) && time.Now().After(cert.NotBefore) && time.Now().Before(cert.NotAfter)
}
func (i *Identity) Revoke(id string) error {
	i.mu.Lock()
	defer i.mu.Unlock()
	d, ok := i.Devices[id]
	if !ok {
		return errors.New("unknown device")
	}
	old := d
	d.Revoked = true
	i.Devices[id] = d
	if e := i.save(); e != nil {
		i.Devices[id] = old
		return e
	}
	return nil
}
func (i *Identity) List() []Device {
	i.mu.Lock()
	defer i.mu.Unlock()
	out := []Device{}
	for _, d := range i.Devices {
		d.Certificate = nil
		out = append(out, d)
	}
	return out
}
