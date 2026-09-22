// dock-release keeps the update signing key in the Windows DPAPI vault.
package main

import (
	"bytes"
	"codexdock/internal/vault"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"flag"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"time"
)

func main() {
	pub := flag.String("public", "", "write public DER key to this file")
	payload := flag.String("payload", "", "JSON payload file to sign")
	output := flag.String("out", "", "signed envelope output file")
	apk := flag.String("sign-apk", "", "unsigned APK Linux path")
	apkOut := flag.String("apk-out", "", "signed APK Linux path")
	helper := flag.String("helper", "", "Linux path to scripts/sign-apk.py")
	java := flag.String("java", "", "Linux JDK directory")
	signer := flag.String("apksigner", "", "Linux apksigner.jar path")
	flag.Parse()
	if *apk != "" {
		if e := signAPK(*apk, *apkOut, *helper, *java, *signer); e != nil {
			fmt.Fprintln(os.Stderr, "APK signing failed:", e)
			os.Exit(1)
		}
		return
	}
	if e := run(*pub, *payload, *output); e != nil {
		fmt.Fprintln(os.Stderr, "Release signing failed:", e)
		os.Exit(1)
	}
}
func run(pub, payload, out string) error {
	dir, e := os.UserConfigDir()
	if e != nil {
		return e
	}
	path := filepath.Join(dir, "CodexDockPublicRelease", "update-signing.dpapi")
	b, e := vault.Load(path)
	if e != nil {
		return e
	}
	var key *ecdsa.PrivateKey
	if len(b) == 0 {
		if pub == "" {
			return fmt.Errorf("initialize public trust key first")
		}
		key, e = ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
		if e != nil {
			return e
		}
		b, e = x509.MarshalPKCS8PrivateKey(key)
		if e != nil {
			return e
		}
		if e = vault.Save(path, b); e != nil {
			return e
		}
	} else {
		k, e := x509.ParsePKCS8PrivateKey(b)
		if e != nil {
			return e
		}
		var ok bool
		key, ok = k.(*ecdsa.PrivateKey)
		if !ok {
			return fmt.Errorf("invalid signing key")
		}
	}
	if pub != "" {
		der, e := x509.MarshalPKIXPublicKey(&key.PublicKey)
		if e != nil {
			return e
		}
		if e = os.WriteFile(pub, der, 0644); e != nil {
			return e
		}
		fmt.Println("Public update trust key exported")
	}
	if payload != "" {
		if out == "" {
			return fmt.Errorf("output required")
		}
		data, e := os.ReadFile(payload)
		if e != nil {
			return e
		}
		if len(data) > 16384 || !json.Valid(data) {
			return fmt.Errorf("invalid payload")
		}
		h := sha256.Sum256(data)
		sig, e := ecdsa.SignASN1(rand.Reader, key, h[:])
		if e != nil {
			return e
		}
		env := map[string]string{"payload": base64.StdEncoding.EncodeToString(data), "signature": base64.StdEncoding.EncodeToString(sig)}
		b, e := json.Marshal(env)
		if e != nil {
			return e
		}
		if e = os.WriteFile(out, b, 0644); e != nil {
			return e
		}
		fmt.Println("Signed update envelope written")
	}
	return nil
}

func signAPK(apk, out, helper, java, signer string) error {
	if out == "" || helper == "" || java == "" || signer == "" {
		return fmt.Errorf("signing paths required")
	}
	dir, e := os.UserConfigDir()
	if e != nil {
		return e
	}
	path := filepath.Join(dir, "CodexDockPublicRelease", "apk-signing.dpapi")
	state, e := vault.Load(path)
	if e != nil {
		return e
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	if len(state) == 0 {
		command := exec.CommandContext(ctx, "wsl.exe", "--exec", "python3", helper, "init", java, signer)
		state, e = command.Output()
		if e != nil || !json.Valid(state) {
			return fmt.Errorf("cannot initialize APK signing identity")
		}
		if e = vault.Save(path, state); e != nil {
			return e
		}
	}
	command := exec.CommandContext(ctx, "wsl.exe", "--exec", "python3", helper, "sign", java, signer, apk, out)
	command.Stdin = bytes.NewReader(state)
	if e = command.Run(); e != nil {
		return fmt.Errorf("APK signer failed")
	}
	fmt.Println("APK signed using DPAPI-protected release identity")
	return nil
}
