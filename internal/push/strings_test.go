package push

import (
	"encoding/json"
	"encoding/xml"
	"os"
	"strings"
	"testing"

	"github.com/useopendesk/opendesk/internal/notifyprefs"
)

// The iPhone app shows a push from its own strings (Payload's loc keys), so every
// notification type has a title and a body there.
func TestIPhoneHasPushStrings(t *testing.T) {
	raw, err := os.ReadFile("../../ios/Opendesk/Resources/Localizable.xcstrings")
	if err != nil {
		t.Fatal(err)
	}
	var catalog struct {
		Strings map[string]struct {
			Localizations map[string]struct {
				StringUnit struct {
					Value string `json:"value"`
				} `json:"stringUnit"`
			} `json:"localizations"`
		} `json:"strings"`
	}
	if err := json.Unmarshal(raw, &catalog); err != nil {
		t.Fatal(err)
	}
	for _, typ := range notifyprefs.Types {
		for _, part := range []string{"title", "body"} {
			key := "push." + typ.Type + "." + part
			v := strings.TrimSpace(catalog.Strings[key].Localizations["en"].StringUnit.Value)
			if v == "" {
				t.Errorf("%s has no English text in ios/Opendesk/Resources/Localizable.xcstrings", key)
			}
			if part == "title" && strings.Contains(v, "%@") {
				t.Errorf("%s uses the ticket number, which only the body gets", key)
			}
		}
	}
}

// The Android app shows a push from its own strings too (FCM's loc keys, push_<type>_title
// and push_<type>_body), so every notification type has a title and a body there. Only the
// ticket number (%1$s) may appear, and only in the body.
func TestAndroidHasPushStrings(t *testing.T) {
	raw, err := os.ReadFile("../../android/app/src/main/res/values/strings.xml")
	if err != nil {
		t.Fatal(err)
	}
	var res struct {
		Strings []struct {
			Name  string `xml:"name,attr"`
			Value string `xml:",chardata"`
		} `xml:"string"`
	}
	if err := xml.Unmarshal(raw, &res); err != nil {
		t.Fatal(err)
	}
	have := map[string]string{}
	for _, s := range res.Strings {
		have[s.Name] = strings.TrimSpace(s.Value)
	}
	for _, typ := range notifyprefs.Types {
		for _, part := range []string{"title", "body"} {
			key := "push_" + typ.Type + "_" + part
			v := have[key]
			if v == "" {
				t.Errorf("%s has no text in android/app/src/main/res/values/strings.xml", key)
			}
			if part == "title" && strings.Contains(v, "%") {
				t.Errorf("%s uses an argument, which only the body gets", key)
			}
			if rest := strings.ReplaceAll(v, "%1$s", ""); strings.Contains(rest, "%") {
				t.Errorf("%s uses a placeholder other than %%1$s", key)
			}
		}
	}
}
