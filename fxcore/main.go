// Command fxcore runs the Firefox VPN core (armanlife/arman-vpn-client,
// GPL-3.0) headless as a child process of Tartarus Portal. TEST BUILD
// ONLY (foxy-test branch); not part of a public release yet.
//
// CI copies this folder into the upstream core module at
// core/cmd/fxcore (the core keeps its packages under internal/) and
// builds it as libfxcore.so, shipped in nativeLibraryDir like Psiphon.
//
// The core listens as a SOCKS5/HTTP proxy on -listen; Tartarus routes
// the TUN through Xray with a SOCKS outbound to that address. A private,
// token-protected API (token in <data-dir>/local-api.token, header
// X-Local-Token) manages accounts/sign-in; this runner prints
// "FXCORE_READY <host:port>" once that API answers. Stops on SIGTERM or
// when stdin closes (the app died), so no orphan stays behind.
package main

import (
	_ "embed"
	"flag"
	"fmt"
	"io"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/armanlife/arman-vpn-client/core/internal/config"
	"github.com/armanlife/arman-vpn-client/core/internal/logx"
	"github.com/armanlife/arman-vpn-client/core/internal/service"
)

// Root CAs Mozilla's servers chain to that older Android stores lack
// (copied from upstream core/mobile, GPL-3.0).
//
//go:embed extra-roots.pem
var extraRoots []byte

const (
	apexCerts   = "/apex/com.android.conscrypt/cacerts"
	systemCerts = "/system/etc/security/cacerts"
	userCerts   = "/data/misc/keychain/certs-added"
)

// useAndroidRoots points Go's certificate checks at Android's roots
// plus extraRoots; a static Linux binary finds no roots on Android.
func useAndroidRoots(dataDir string) {
	if _, err := os.Stat(systemCerts); err != nil {
		return
	}
	file := filepath.Join(dataDir, "extra-roots.pem")
	if err := os.WriteFile(file, extraRoots, 0o600); err != nil {
		return
	}
	store := systemCerts
	if _, err := os.Stat(apexCerts); err == nil {
		store = apexCerts
	}
	_ = os.Setenv("SSL_CERT_DIR", strings.Join([]string{store, userCerts}, ":"))
	_ = os.Setenv("SSL_CERT_FILE", file)
}

func main() {
	dataDir := flag.String("data-dir", "", "data folder (required)")
	listen := flag.String("listen", "127.0.0.1:1819", "local SOCKS5/HTTP proxy address")
	country := flag.String("country", "fastest", `location: "" recommended, "fastest", or a country code`)
	transport := flag.String("transport", "h2", "h2, h3 or h1")
	off := flag.Bool("off", false, "account management only: proxy stays off")
	flag.Parse()
	if strings.TrimSpace(*dataDir) == "" {
		fmt.Fprintln(os.Stderr, "fxcore: -data-dir is required")
		os.Exit(2)
	}
	if err := run(*dataDir, *listen, *country, *transport, *off); err != nil {
		fmt.Fprintf(os.Stderr, "fxcore: %v\n", err)
		os.Exit(1)
	}
}

func run(dataDir, listen, country, transport string, off bool) error {
	paths, err := service.ResolveDataPaths(dataDir)
	if err != nil {
		return err
	}
	useAndroidRoots(paths.Dir)
	logx.SetOutput(os.Stderr)

	// Settings Tartarus owns, written before the service reads them.
	cfg, _, err := config.Load(paths.Config)
	if err != nil {
		return err
	}
	cfg.Proxy.Listen = listen
	cfg.Proxy.Country = strings.TrimSpace(country)
	cfg.Proxy.Server = ""
	cfg.Proxy.Transport = transport
	cfg.Proxy.IdleSleep = 0
	cfg.Network.WarpEnabled = false
	cfg.Network.UpstreamProxyEnabled = false
	cfg.Network.UpstreamProxy = ""
	cfg.Network.UpstreamProxyUsername = ""
	cfg.Network.UpstreamProxyPassword = ""
	cfg.Routing.Enabled = false
	cfg.SystemProxy.Mode = config.SystemProxyClear
	if err := config.Save(paths.Config, cfg); err != nil {
		return err
	}

	d, err := service.NewDaemon(paths, false)
	if err != nil {
		return err
	}
	d.UsePrivateDashboard()
	// Like upstream Android: proxy stays Off until the app turns it on
	// via POST /api/power after sign-in. Connecting with no account yet
	// only spins a retry loop against Mozilla during sign-in.
	d.Off()

	stop := make(chan struct{}, 1)
	signals := make(chan os.Signal, 1)
	signal.Notify(signals, os.Interrupt, syscall.SIGTERM)
	go func() { <-signals; stop <- struct{}{} }()
	go func() { _, _ = io.Copy(io.Discard, os.Stdin); stop <- struct{}{} }()
	go func() { <-stop; d.Shutdown() }()

	go func() {
		for i := 0; i < 200; i++ {
			if addr := d.PrivateDashboardAddress(); addr != "" {
				fmt.Printf("FXCORE_READY %s\n", addr)
				return
			}
			time.Sleep(100 * time.Millisecond)
		}
		fmt.Fprintln(os.Stderr, "fxcore: the API did not come up")
	}()
	return d.Run()
}
