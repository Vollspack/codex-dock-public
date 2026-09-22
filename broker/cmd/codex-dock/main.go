package main

import (
	"bufio"
	"codexdock/internal/attachments"
	"codexdock/internal/childprocess"
	"codexdock/internal/codex"
	"codexdock/internal/dock"
	"codexdock/internal/vault"
	"codexdock/internal/workspaces"
	"context"
	"crypto/tls"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	qrcode "github.com/skip2/go-qrcode"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

func main() {
	if e := run(); e != nil {
		fmt.Fprintln(os.Stderr, "Codex Dock:", e)
		os.Exit(1)
	}
}
func run() error {
	check := flag.Bool("check", false, "check Windows/WSL connection without opening a network listener")
	listen := flag.String("listen", "0.0.0.0:9741", "HTTPS listener")
	address := flag.String("address", "", "LAN IP or DNS name for QR invitation (without scheme or port)")
	distro := flag.String("distro", "", "WSL distribution (empty: default)")
	user := flag.String("user", "", "WSL user (empty: default)")
	codexPath := flag.String("codex", "", "Codex path inside WSL (empty: discover)")
	flag.Parse()
	if runtime.GOOS != "windows" {
		return errors.New("this build requires Windows; use go test for isolated Linux tests")
	}
	restoreConsole, e := prepareConsole()
	if e != nil {
		return fmt.Errorf("Konsoleneingabe konnte nicht vorbereitet werden: %w", e)
	}
	defer restoreConsole()
	dir, e := os.UserConfigDir()
	if e != nil {
		return e
	}
	state := filepath.Join(dir, "CodexDock", "identity.dpapi")
	data, e := vault.Load(state)
	if e != nil {
		return errors.New("identity store cannot be read; refusing to reset identity")
	}
	identity, e := dock.NewIdentity(data, func(b []byte) error { return vault.Save(state, b) })
	if e != nil {
		return e
	}
	wsl := []string{}
	if *distro != "" {
		wsl = append(wsl, "-d", *distro)
	}
	if *user != "" {
		wsl = append(wsl, "-u", *user)
	}
	wsl = append(wsl, "--exec")
	runWSL := func(args ...string) (string, error) {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		cmd := exec.CommandContext(ctx, "wsl.exe", append(append([]string{}, wsl...), args...)...)
		childprocess.IsolateConsole(cmd)
		b, e := cmd.Output()
		return strings.TrimSpace(string(b)), e
	}
	if *codexPath == "" {
		*codexPath, e = runWSL("sh", "-lc", "command -v codex")
		if e != nil || !strings.HasPrefix(*codexPath, "/") || strings.ContainsAny(*codexPath, "\r\n") {
			return errors.New("Codex not found; use --codex /absolute/path")
		}
	}
	if _, e = runWSL(*codexPath, "app-server", "daemon", "start"); e != nil {
		return errors.New("Codex daemon could not start")
	}
	proxy := append([]string{"wsl.exe"}, wsl...)
	proxy = append(proxy, *codexPath, "app-server", "proxy")
	if *check {
		ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
		defer cancel()
		client, e := codex.Connect(ctx, proxy)
		if e != nil {
			return fmt.Errorf("Codex handshake failed: %w", e)
		}
		defer client.Close()
		raw, e := client.Call(ctx, "thread/loaded/list", map[string]any{})
		if e != nil {
			return e
		}
		var result struct {
			Data []string `json:"data"`
		}
		if e = json.Unmarshal(raw, &result); e != nil {
			return e
		}
		manager := workspaces.CommandManager(append(append([]string{"wsl.exe"}, wsl...), "python3"), "")
		if _, e = manager(ctx, workspaces.Request{Action: "list"}); e != nil {
			return fmt.Errorf("WSL workspace helper: %w", e)
		}
		fmt.Printf("Windows -> WSL -> Codex: OK; %d geladene Sessions; DPAPI-Identität geprüft.\n", len(result.Data))
		return nil
	}
	server := dock.NewServer(identity, func(ctx context.Context) (dock.Backend, error) { return codex.Connect(ctx, proxy) })
	server.Workspaces = workspaces.CommandManager(append(append([]string{"wsl.exe"}, wsl...), "python3"), "")
	server.StoreAttachments = attachments.CommandStore(append(append([]string{"wsl.exe"}, wsl...), "python3"), "")
	config, e := server.TLSConfig()
	if e != nil {
		return e
	}
	listener, e := net.Listen("tcp", *listen)
	if e != nil {
		return e
	}
	defer listener.Close()
	httpServer := &http.Server{Handler: server.Handler(), ReadHeaderTimeout: 5 * time.Second, ReadTimeout: 15 * time.Second, WriteTimeout: 15 * time.Second, IdleTimeout: 30 * time.Second, MaxHeaderBytes: 8192, ErrorLog: log.New(os.Stderr, "Broker: ", log.LstdFlags)}
	defer httpServer.Close()
	go func() { httpServer.Serve(tls.NewListener(dock.Limit(listener, 64), config)) }()
	host, port, _ := net.SplitHostPort(listener.Addr().String())
	if *address != "" {
		host = *address
	} else if host == "0.0.0.0" || host == "::" {
		host = localIP()
	}
	url := "https://" + net.JoinHostPort(host, port)
	fmt.Println("Codex Dock 0.1.15 — Entwicklungsstand, noch keine Sicherheitsfreigabe")
	fmt.Println("Broker:", url, "| TLS 1.3, registrierte Geräte erforderlich")
	fmt.Println("WSL-Daemon läuft. Neue Sessions wie gewohnt mit codex starten.")
	fmt.Println("Befehle: pair | VERGLEICHSCODE | cancel | sessions | devices | revoke GERÄTE-ID | quit")
	scanner := bufio.NewScanner(os.Stdin)
	done := make(chan struct{})
	defer close(done)
	go func() {
		ticker := time.NewTicker(250 * time.Millisecond)
		defer ticker.Stop()
		last := ""
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				name, code := server.Pairing.Pending()
				if code != "" && code != last {
					fmt.Printf("\nGerät: %q | Vergleichscode: %s\nMit der App vergleichen und nur diesen Code eingeben: ", name, code)
				}
				last = code
			}
		}
	}()
	for {
		fmt.Print("dock> ")
		if !scanner.Scan() {
			break
		}
		parts := strings.Fields(scanner.Text())
		if len(parts) == 0 {
			continue
		}
		switch parts[0] {
		case "pair":
			inv := server.Pairing.Open(url)
			b, _ := json.Marshal(inv)
			qr, e := qrcode.New(string(b), qrcode.Medium)
			if e != nil {
				server.Pairing.Cancel()
				return e
			}
			fmt.Print(qr.ToSmallString(false))
			fmt.Println("QR-Code mit der App scannen; gültig für zwei Minuten. Die Kopplungsanfrage erscheint automatisch.")
		case "pending":
			name, code := server.Pairing.Pending()
			if code == "" {
				fmt.Println("Keine ausstehende Kopplung.")
			} else {
				fmt.Printf("Gerät: %q | Vergleichscode: %s\n", name, code)
			}
		case "approve":
			if len(parts) != 2 {
				fmt.Println("approve VERGLEICHSCODE")
				continue
			}
			if e := server.Pairing.Approve(parts[1]); e != nil {
				fmt.Println("Kopplung nicht bestätigt.")
			} else {
				fmt.Println("Gerät gekoppelt.")
			}
		case "cancel":
			server.Pairing.Cancel()
			fmt.Println("Kopplung geschlossen.")
		case "sessions":
			func() {
				ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
				defer cancel()
				client, err := codex.Connect(ctx, proxy)
				if err != nil {
					fmt.Println("Codex nicht erreichbar")
					return
				}
				defer client.Close()
				page, err := dock.ListSessions(ctx, client, false, "")
				if err != nil {
					fmt.Println("Sessionliste konnte nicht geladen werden")
					return
				}
				fmt.Println("Geladene Codex-Sessions (keine Liste offener Terminalfenster):")
				for _, t := range page.Data {
					fmt.Printf("%s | %q | %q | %s\n", t.ID, t.Name, t.Model, t.Status)
				}
				if page.NextCursor != "" {
					fmt.Println("Weitere Sessions in der App verfügbar.")
				}
			}()
		case "devices":
			for _, d := range identity.List() {
				fmt.Printf("%s %q gesperrt=%t\n", d.ID, d.Name, d.Revoked)
			}
		case "revoke":
			if len(parts) != 2 {
				continue
			}
			if e := server.Revoke(parts[1]); e != nil {
				fmt.Println("Sperren fehlgeschlagen.")
			} else {
				fmt.Println("Gerät gesperrt; Verbindungen geschlossen.")
			}
		case "quit":
			return nil
		default:
			_, pending := server.Pairing.Pending()
			if len(parts) == 1 && pending != "" {
				if server.Pairing.Approve(strings.ToUpper(parts[0])) != nil {
					fmt.Println("Kopplung nicht bestätigt. Code mit der App vergleichen.")
				} else {
					fmt.Println("Gerät gekoppelt.")
				}
			} else {
				fmt.Println("Unbekannter Befehl.")
			}
		}
	}
	return scanner.Err()
}
func localIP() string {
	addrs, _ := net.InterfaceAddrs()
	for _, a := range addrs {
		ip, _, e := net.ParseCIDR(a.String())
		if e == nil && ip.To4() != nil && !ip.IsLoopback() && ip.IsPrivate() {
			return ip.String()
		}
	}
	return "127.0.0.1"
}
