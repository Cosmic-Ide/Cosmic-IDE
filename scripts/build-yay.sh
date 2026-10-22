#!/usr/bin/env bash
set -euo pipefail

export PATH="/usr/bin:/bin:$PATH"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD_DIR="${TMPDIR:-/tmp}/yay-cosmic-build"

echo "=== Building yay for Cosmic IDE (arm64) ==="

if [[ -d "$BUILD_DIR/.git" ]]; then
    echo "Updating existing yay repo in $BUILD_DIR..."
    git -C "$BUILD_DIR" reset --hard HEAD
    git -C "$BUILD_DIR" clean -fd
else
    rm -rf "$BUILD_DIR"
    mkdir -p "$BUILD_DIR"
    git clone --depth 1 https://github.com/Jguer/yay.git "$BUILD_DIR"
fi

cd "$BUILD_DIR"

echo "Vendoring dependencies..."
go mod vendor

echo "Applying Cosmic IDE Android patches..."

# 1. Update go-pacmanconf to execute through ld-linux
cat << 'EOF' > vendor/github.com/Morganamilo/go-pacmanconf/cmd.go
package pacmanconf

import (
	"bytes"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func findLinker(archRoot string) string {
	if env := os.Getenv("GLIBC_LINKER"); env != "" {
		if _, err := os.Stat(env); err == nil {
			return env
		}
	}
	if preload := os.Getenv("LD_PRELOAD"); preload != "" {
		for _, p := range strings.Split(preload, ":") {
			candidate := filepath.Join(filepath.Dir(p), "libld_linux.so")
			if _, err := os.Stat(candidate); err == nil {
				return candidate
			}
		}
	}
	if data, err := os.ReadFile("/proc/self/maps"); err == nil {
		for _, line := range strings.Split(string(data), "\n") {
			if strings.Contains(line, "libld_linux.so") {
				fields := strings.Fields(line)
				if len(fields) >= 6 && strings.HasPrefix(fields[5], "/") {
					return fields[5]
				}
			}
			if strings.Contains(line, "libpath_redirect.so") {
				fields := strings.Fields(line)
				if len(fields) >= 6 && strings.HasPrefix(fields[5], "/") {
					candidate := filepath.Join(filepath.Dir(fields[5]), "libld_linux.so")
					if _, err := os.Stat(candidate); err == nil {
						return candidate
					}
				}
			}
		}
	}
	return filepath.Join(archRoot, "usr/lib/ld-linux-aarch64.so.1")
}

func findPreload(archRoot string) string {
	if preload := os.Getenv("LD_PRELOAD"); preload != "" {
		for _, p := range strings.Split(preload, ":") {
			if strings.Contains(p, "libpath_redirect.so") {
				if _, err := os.Stat(p); err == nil {
					return p
				}
			}
		}
	}
	return filepath.Join(archRoot, "usr/lib/libpath_redirect.so")
}

func pacmanconf(args []string) (string, string, error) {
	var outbuf, errbuf bytes.Buffer

	archRoot := "/data/data/org.cosmicide/files/arch"
	if env := os.Getenv("APP_FILES_DIR"); env != "" {
		archRoot = env
	}

	ldLinux := findLinker(archRoot)
	libDir := filepath.Join(archRoot, "usr/lib")
	preload := findPreload(archRoot)
	pacmanConfBin := filepath.Join(archRoot, "usr/bin/pacman-conf")

	var cmd *exec.Cmd
	if _, err := os.Stat(ldLinux); err == nil {
		cmdArgs := append([]string{
			"--library-path", libDir,
			"--preload", preload,
			pacmanConfBin,
		}, args...)
		cmd = exec.Command(ldLinux, cmdArgs...)
		cmd.Env = append(os.Environ(),
			"APP_FILES_DIR="+archRoot,
			"LD_LIBRARY_PATH="+libDir,
			"PATH="+filepath.Join(archRoot, "usr/bin")+":"+os.Getenv("PATH"),
		)
	} else {
		cmd = exec.Command("pacman-conf", args...)
	}

	cmd.Stdout = &outbuf
	cmd.Stderr = &errbuf

	err := cmd.Run()
	stdout := outbuf.String()
	stderr := errbuf.String()

	return stdout, stderr, err
}
EOF

# 2. Add AndroidWrap helper in pkg/settings/exe
cat << 'EOF' > pkg/settings/exe/android_wrap.go
package exe

import (
	"bytes"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func findLinker(archRoot string) string {
	if env := os.Getenv("GLIBC_LINKER"); env != "" {
		if _, err := os.Stat(env); err == nil {
			return env
		}
	}
	if preload := os.Getenv("LD_PRELOAD"); preload != "" {
		for _, p := range strings.Split(preload, ":") {
			candidate := filepath.Join(filepath.Dir(p), "libld_linux.so")
			if _, err := os.Stat(candidate); err == nil {
				return candidate
			}
		}
	}
	if data, err := os.ReadFile("/proc/self/maps"); err == nil {
		for _, line := range strings.Split(string(data), "\n") {
			if strings.Contains(line, "libld_linux.so") {
				fields := strings.Fields(line)
				if len(fields) >= 6 && strings.HasPrefix(fields[5], "/") {
					return fields[5]
				}
			}
			if strings.Contains(line, "libpath_redirect.so") {
				fields := strings.Fields(line)
				if len(fields) >= 6 && strings.HasPrefix(fields[5], "/") {
					candidate := filepath.Join(filepath.Dir(fields[5]), "libld_linux.so")
					if _, err := os.Stat(candidate); err == nil {
						return candidate
					}
				}
			}
		}
	}
	return filepath.Join(archRoot, "usr/lib/ld-linux-aarch64.so.1")
}

func findPreload(archRoot string) string {
	if preload := os.Getenv("LD_PRELOAD"); preload != "" {
		for _, p := range strings.Split(preload, ":") {
			if strings.Contains(p, "libpath_redirect.so") {
				if _, err := os.Stat(p); err == nil {
					return p
				}
			}
		}
	}
	return filepath.Join(archRoot, "usr/lib/libpath_redirect.so")
}

func AndroidWrap(cmd *exec.Cmd, isRoot bool) *exec.Cmd {
	if cmd == nil {
		return nil
	}

	archRoot := "/data/data/org.cosmicide/files/arch"
	if env := os.Getenv("APP_FILES_DIR"); env != "" {
		archRoot = env
	}

	ldLinux := findLinker(archRoot)
	if _, err := os.Stat(ldLinux); err != nil {
		return cmd
	}

	libDir := filepath.Join(archRoot, "usr/lib")
	preload := findPreload(archRoot)
	bashBin := filepath.Join(archRoot, "usr/bin/bash")

	binPath := cmd.Path
	if !filepath.IsAbs(binPath) {
		if lp, err := exec.LookPath(binPath); err == nil {
			binPath = lp
		} else {
			candidate := filepath.Join(archRoot, "usr/bin", binPath)
			if _, err := os.Stat(candidate); err == nil {
				binPath = candidate
			}
		}
	}

	isElf := false
	if f, err := os.Open(binPath); err == nil {
		magic := make([]byte, 4)
		if n, _ := f.Read(magic); n == 4 {
			if bytes.Equal(magic, []byte{0x7f, 'E', 'L', 'F'}) {
				isElf = true
			}
		}
		f.Close()
	}

	origArgs := cmd.Args
	if len(origArgs) > 1 {
		origArgs = origArgs[1:]
	} else {
		origArgs = nil
	}

	cmd.Path = ldLinux
	if isElf {
		cmd.Args = append([]string{
			ldLinux,
			"--library-path", libDir,
			"--preload", preload,
			binPath,
		}, origArgs...)
	} else {
		cmd.Args = append([]string{
			ldLinux,
			"--library-path", libDir,
			"--preload", preload,
			bashBin,
			binPath,
		}, origArgs...)
	}

	envMap := make(map[string]string)
	for _, e := range os.Environ() {
		if parts := strings.SplitN(e, "=", 2); len(parts) == 2 {
			envMap[parts[0]] = parts[1]
		}
	}
	for _, e := range cmd.Env {
		if parts := strings.SplitN(e, "=", 2); len(parts) == 2 {
			envMap[parts[0]] = parts[1]
		}
	}

	envMap["APP_FILES_DIR"] = archRoot
	envMap["LD_LIBRARY_PATH"] = libDir
	envMap["PATH"] = filepath.Join(archRoot, "usr/bin") + ":" + filepath.Join(archRoot, "bin") + ":" + envMap["PATH"]
	envMap["HOME"] = filepath.Join(archRoot, "home")
	envMap["TMPDIR"] = filepath.Join(archRoot, "tmp")
	envMap["SSL_CERT_FILE"] = filepath.Join(archRoot, "etc/ssl/certs/ca-certificates.crt")
	if isRoot {
		envMap["FAKE_ROOT"] = "1"
		envMap["FAKEROOTKEY"] = "1"
	} else {
		delete(envMap, "FAKE_ROOT")
		delete(envMap, "FAKEROOTKEY")
	}

	newEnv := make([]string, 0, len(envMap))
	for k, v := range envMap {
		newEnv = append(newEnv, k+"="+v)
	}
	cmd.Env = newEnv

	return cmd
}
EOF

# 3. Patch cmd_builder.go
python3 - << 'PYEOF'
with open("pkg/settings/exe/cmd_builder.go", "r") as f:
    content = f.read()

# Disable deElevateCommand on Cosmic IDE
content = content.replace(
    'func (c *CmdBuilder) deElevateCommand(ctx context.Context, cmd *exec.Cmd) *exec.Cmd {',
    'func (c *CmdBuilder) deElevateCommand(ctx context.Context, cmd *exec.Cmd) *exec.Cmd {\n\tif os.Getenv("APP_FILES_DIR") != "" || os.Geteuid() != 0 {\n\t\treturn cmd\n\t}'
)

# BuildGPGCmd, BuildGitCmd, BuildMakepkgCmd do NOT run as root
content = content.replace(
    'func (c *CmdBuilder) BuildGPGCmd(ctx context.Context, extraArgs ...string) *exec.Cmd {',
    'func (c *CmdBuilder) BuildGPGCmd(ctx context.Context, extraArgs ...string) *exec.Cmd {\n\tdefer func() {}()'
)

# Patch individual builder returns:
content = content.replace(
    'return AndroidWrap(cmd)\n}',
    'return AndroidWrap(cmd, false)\n}'
)
content = content.replace(
    'return cmd\n}',
    'return AndroidWrap(cmd, false)\n}'
)

content = content.replace(
    'return exec.CommandContext(ctx, c.SudoBin, argArr...)',
    'return AndroidWrap(exec.CommandContext(ctx, c.SudoBin, argArr...), true)'
)
content = content.replace(
    'return exec.CommandContext(ctx, c.SudoBin, "-c", strings.Join(ogArgs, " "))',
    'return AndroidWrap(exec.CommandContext(ctx, c.SudoBin, "-c", strings.Join(ogArgs, " ")), true)'
)

# In BuildPacmanCmd, don't demand sudo if on Cosmic IDE
content = content.replace(
    'if os.Geteuid() != 0 {',
    'if os.Geteuid() != 0 && os.Getenv("APP_FILES_DIR") == "" {'
)

# BuildPacmanCmd uses needsRoot
content = content.replace(
    'return exec.CommandContext(ctx, argArr[0], argArr[1:]...)',
    'return AndroidWrap(exec.CommandContext(ctx, argArr[0], argArr[1:]...), needsRoot)'
)

with open("pkg/settings/exe/cmd_builder.go", "w") as f:
    f.write(content)
PYEOF

# 4. Patch main.go to setup DNS & SSL & TMPDIR
python3 - << 'PYEOF'
with open("main.go", "r") as f:
    content = f.read()

content = content.replace(
    'import (',
    'import (\n\t"net"\n\t"path/filepath"\n\t"time"'
)

init_func = """
func init() {
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := net.Dialer{Timeout: 5 * time.Second}
			conn, err := d.DialContext(ctx, "udp", "8.8.8.8:53")
			if err != nil {
				return d.DialContext(ctx, "udp", "1.1.1.1:53")
			}
			return conn, nil
		},
	}

	archRoot := "/data/data/org.cosmicide/files/arch"
	if appFiles := os.Getenv("APP_FILES_DIR"); appFiles != "" {
		archRoot = appFiles
	}
	certPath := filepath.Join(archRoot, "etc/ssl/certs/ca-certificates.crt")
	if os.Getenv("SSL_CERT_FILE") == "" {
		if _, err := os.Stat(certPath); err == nil {
			os.Setenv("SSL_CERT_FILE", certPath)
		}
	}
	if os.Getenv("TMPDIR") == "" {
		tmpDir := filepath.Join(archRoot, "tmp")
		os.MkdirAll(tmpDir, 0755)
		os.Setenv("TMPDIR", tmpDir)
	}
}
"""

content = content.replace("func main() {", init_func + "\nfunc main() {")

with open("main.go", "w") as f:
    f.write(content)
PYEOF

# 5. Patch faccessat2 in Go vendor and runtime
# Android's seccomp filter for untrusted apps blocks SYS_faccessat2 (439) with SIGSYS.
# Go's standard library and unix package fall back cleanly to faccessat/stat if ENOSYS is returned.
echo "Patching faccessat2 to prevent SIGSYS on Android..."
python3 - << 'PYEOF'
import json, os, subprocess

p = "vendor/golang.org/x/sys/unix/zsyscall_linux.go"
if os.path.exists(p):
    with open(p, "r") as f:
        s = f.read()
    target = """func Faccessat2(dirfd int, path string, mode uint32, flags int) (err error) {
\tvar _p0 *byte
\t_p0, err = BytePtrFromString(path)
\tif err != nil {
\t\treturn
\t}
\t_, _, e1 := Syscall6(SYS_FACCESSAT2, uintptr(dirfd), uintptr(unsafe.Pointer(_p0)), uintptr(mode), uintptr(flags), 0, 0)
\tif e1 != 0 {
\t\terr = errnoErr(e1)
\t}
\treturn
}"""
    replacement = """func Faccessat2(dirfd int, path string, mode uint32, flags int) (err error) {
\treturn ENOSYS
}"""
    if target in s:
        with open(p, "w") as f:
            f.write(s.replace(target, replacement))
        print("Patched vendor Faccessat2")

# Create overlay for internal/syscall/unix/eaccess.go and syscall/syscall_linux.go
overlay_dir = "/tmp/go-overlay"
os.makedirs(overlay_dir, exist_ok=True)

with open(f"{overlay_dir}/eaccess.go", "w") as f:
    f.write("""package unix
import "syscall"
func Eaccess(path string, mode uint32) error {
    return syscall.ENOSYS
}
""")

goroot = subprocess.check_output(["go", "env", "GOROOT"]).decode().strip()
orig_syscall = f"{goroot}/src/syscall/syscall_linux.go"
if os.path.exists(orig_syscall):
    with open(orig_syscall, "r") as f:
        s = f.read()
    s_mod = s.replace('if runtime.GOOS != "android"', 'if runtime.GOOS == "never"')
    with open(f"{overlay_dir}/syscall_linux.go", "w") as f:
        f.write(s_mod)

overlay = {
    "Replace": {
        f"{goroot}/src/internal/syscall/unix/eaccess.go": f"{overlay_dir}/eaccess.go",
        f"{goroot}/src/syscall/syscall_linux.go": f"{overlay_dir}/syscall_linux.go"
    }
}
with open(f"{overlay_dir}/overlay.json", "w") as f:
    json.dump(overlay, f, indent=2)
print("Created Go overlay to disable faccessat2")
PYEOF

echo "Compiling yay for linux/arm64..."
CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -buildvcs=false -mod=vendor -overlay /tmp/go-overlay/overlay.json -trimpath -ldflags="-s -w -X main.yayVersion=13.0.1" -o "$ROOT/scripts/yay-arm64"

ASSETS_DIR="$ROOT/app/src/main/assets"
mkdir -p "$ASSETS_DIR"
cp -f "$ROOT/scripts/yay-arm64" "$ASSETS_DIR/yay"
chmod 755 "$ASSETS_DIR/yay"

echo "Done! Binary built at $ROOT/scripts/yay-arm64 and copied to $ASSETS_DIR/yay"

