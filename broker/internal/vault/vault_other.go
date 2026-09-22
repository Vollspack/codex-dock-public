//go:build !windows

package vault

import "errors"

func Load(string) ([]byte, error) {
	return nil, errors.New("persistent broker identity requires Windows DPAPI")
}
func Save(string, []byte) error {
	return errors.New("persistent broker identity requires Windows DPAPI")
}
