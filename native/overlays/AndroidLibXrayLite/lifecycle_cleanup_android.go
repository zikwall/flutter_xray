//go:build android

package libv2ray

// CleanupLoop preserves the existing Android binding. Since v26.12.11,
// startCore closes failed instances itself and StopLoop is idempotent.
func (x *CoreController) CleanupLoop() {
	_ = x.StopLoop()
}
