# react-native-draft-rescue

Your user fills in a long form, opens the camera, and Android closes your app to free memory. They come back to an empty form, and the photo is gone.

This package brings both back.

- **Form text** is saved as the user types.
- **Camera and gallery photos** are stored even if your app was killed while the camera was open.
- **No setup.** One hook, no provider, no changes to `MainActivity`.

> **Android only for now.** On iOS the form works, but drafts are kept in memory only and photo calls fail with `unsupported`.

## Requirements

React Native 0.76+ with the New Architecture, Android 7.0+ (API 24). Expo needs a development build; Expo Go will not work.

## Install

```sh
npm install react-native-draft-rescue
```

Rebuild the app afterwards.

## Use

```tsx
import { useDraft } from 'react-native-draft-rescue';

function KycForm({ userId }) {
  const draft = useDraft(`kyc-${userId}`, { name: '', idPhoto: null });

  if (!draft.ready) return null;

  return (
    <>
      {draft.restored && <Text>We kept your unfinished form.</Text>}
      <TextInput
        value={draft.values.name}
        onChangeText={(name) => draft.setValues({ name })}
      />
      {draft.values.idPhoto && <Image source={{ uri: draft.values.idPhoto }} style={styles.photo} />}
      <Button title="Take photo" onPress={() => draft.capturePhoto('idPhoto')} />
      <Button
        title="Submit"
        onPress={async () => {
          await upload(draft.values);
          await draft.clear();
        }}
      />
    </>
  );
}
```

A photo field starts as `null` and later holds a `file://` URI. Values must be JSON: text, numbers, booleans, lists and plain objects.

Put the user id in the key when people share a phone, so nobody sees another person's draft.

## `useDraft(key, initial, options?)`

| Returns | Meaning |
|---|---|
| `ready` | `false` until the saved draft has been looked up |
| `restored` | `true` when the form was filled from a saved draft |
| `values` | The current form |
| `error` | Why the last automatic save or load failed, or `null` |
| `setValues(changes)` | Change some fields |
| `capturePhoto(field)` | Open the camera. Gives the URI, or `null` when cancelled |
| `pickPhoto(field)` | Open the gallery. Same result |
| `flush()` | Save now |
| `clear()` | Delete the draft and its photos, and reset the form |

| Option | Default | Meaning |
|---|---|---|
| `debounceMs` | `300` | Wait this long after the last change before saving |
| `expiresAfterMs` | 7 days | Forget the draft this long after the last change |
| `version` | `1` | Raise it when your form fields change. Older drafts are deleted |

`initial` and `options` are read once per key.

## `DraftRescue`

| Function | Purpose |
|---|---|
| `listDrafts()` | Unfinished drafts, newest first: `key`, `updatedAt`, `hasRescuedPhoto` |
| `deleteDraft(key)` | Delete one draft and its photos |
| `clearAll()` | Delete everything. Call it on logout |

After Android kills an app, it usually starts again on the first screen. Use `listDrafts()` there to offer "Continue your form?", then open the form. `useDraft` does the rest. The photo may appear a moment after the text, because Android starts your form and saves the photo at the same time.

## Errors

Failed calls throw a `DraftRescueError` with a `code`:

| Code | Meaning |
|---|---|
| `permission-denied` | The user refused the camera |
| `no-app` | No camera or gallery app was found |
| `photo-failed` | The photo was empty or could not be saved |
| `busy` | Another photo is already being taken |
| `not-visible` | The app is not on screen |
| `storage-failed` | The phone could not save, for example because it is full |
| `not-linked` | Rebuild the Android app |
| `unsupported` | Photos on iOS |

The camera permission is requested only if your app already lists `CAMERA` in its manifest. Otherwise none is needed.

## Privacy

- Form values are encrypted with AES-256-GCM. The key is held by Android Keystore.
- **Photos are not encrypted.** They are in your app's private storage, which other apps cannot read on a normal phone.
- Drafts and photos are left out of Android backups.
- `clear()` and `clearAll()` delete the files. Copy or upload a photo before you call them.
- An expired draft is deleted the next time it is opened or listed, not at the exact minute.

## Limits

- One photo per field. No video, resizing or upload.
- Photos keep the size the camera gives them.
- If the user swipes your app away while the camera is open, that photo is lost. The form text is kept.

## Test it in your app

1. Fill in the form and open the camera.
2. Run `adb shell am kill your.app.id`.
3. Take the photo and accept it.

The form should return with the text and the photo.

## Licence

MIT
