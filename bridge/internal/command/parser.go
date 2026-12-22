package command

import "strings"

// Kind identifies a parsed WeCom command.
type Kind int

const (
	KindIgnore Kind = iota
	KindPing
	KindHelp
	KindForget
)

// Parsed represents a parsed user command from a WeCom text message.
type Parsed struct {
	Kind Kind
	Args []string
}

// Parse trims whitespace, collapses runs of spaces, and matches supported commands
// case-insensitively. Any non-command text returns KindIgnore.
func Parse(raw string) Parsed {
	fields := strings.Fields(strings.TrimSpace(raw))
	if len(fields) == 0 {
		return Parsed{Kind: KindIgnore}
	}

	switch strings.ToLower(fields[0]) {
	case "ping":
		return Parsed{
			Kind: KindPing,
			Args: fields[1:],
		}
	case "help":
		if len(fields) == 1 {
			return Parsed{Kind: KindHelp}
		}
		return Parsed{Kind: KindIgnore}
	case "forget":
		return Parsed{
			Kind: KindForget,
			Args: fields[1:],
		}
	default:
		return Parsed{Kind: KindIgnore}
	}
}
