package core

import (
	"testing"

	"github.com/google/uuid"
)

func TestCollabThread(t *testing.T) {
	id := uuid.New()
	raw := id.String()
	bad := "not-a-uuid"
	if got := collabThread("collab_assigned", &raw); got == nil || *got != id {
		t.Fatalf("collab_assigned: %v", got)
	}
	if got := collabThread("collab_mention", &raw); got == nil || *got != id {
		t.Fatalf("collab_mention: %v", got)
	}
	if collabThread("customer_replied", &raw) != nil {
		t.Fatal("only Collab alerts carry a thread")
	}
	if collabThread("collab_mention", &bad) != nil || collabThread("collab_mention", nil) != nil {
		t.Fatal("a missing or malformed id carries none")
	}
}
