import { useEffect, useState } from 'react';
import {
  Button,
  Image,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { DraftRescue, useDraft } from 'react-native-draft-rescue';

export default function App() {
  const [message, setMessage] = useState('');
  const [drafts, setDrafts] = useState(0);
  const { values, ...draft } = useDraft('kyc-form', {
    name: '',
    idNumber: '',
    idPhoto: null,
    selfie: null,
  });

  useEffect(() => {
    DraftRescue.listDrafts().then((list) => setDrafts(list.length));
  }, []);

  const photo = async (
    field: 'idPhoto' | 'selfie',
    source: 'camera' | 'gallery'
  ) => {
    try {
      const uri =
        source === 'camera'
          ? await draft.capturePhoto(field)
          : await draft.pickPhoto(field);
      setMessage(uri ? 'Photo added' : 'Cancelled');
    } catch (e) {
      setMessage(`Error: ${(e as { code?: string }).code}`);
    }
  };

  if (!draft.ready) return <Text style={styles.page}>Loading</Text>;

  return (
    <ScrollView
      contentContainerStyle={styles.page}
      keyboardShouldPersistTaps="handled"
    >
      <Text style={styles.title}>KYC form</Text>
      <Text testID="status">
        {draft.restored ? 'Draft restored' : 'New form'} | drafts at start:{' '}
        {drafts}
      </Text>
      <TextInput
        testID="name"
        style={styles.input}
        placeholder="Full name"
        value={values.name}
        onChangeText={(name) => draft.setValues({ name })}
      />
      <TextInput
        testID="idNumber"
        style={styles.input}
        placeholder="ID number"
        value={values.idNumber}
        onChangeText={(idNumber) => draft.setValues({ idNumber })}
      />
      {(['idPhoto', 'selfie'] as const).map((field) => (
        <View key={field} style={styles.photo}>
          <Text testID={`${field}-state`}>
            {field}: {values[field] ? 'attached' : 'empty'}
          </Text>
          {values[field] ? (
            <Image source={{ uri: values[field] }} style={styles.image} />
          ) : null}
          <Button
            title={`Camera ${field}`}
            onPress={() => photo(field, 'camera')}
          />
          <Button
            title={`Gallery ${field}`}
            onPress={() => photo(field, 'gallery')}
          />
        </View>
      ))}
      <Button
        title="Submit"
        onPress={async () => {
          await draft.clear();
          setMessage('Sent, draft deleted');
        }}
      />
      <Text testID="message">{message || draft.error?.message}</Text>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  page: { padding: 24, paddingTop: 64, gap: 12 },
  title: { fontSize: 24, fontWeight: '600' },
  input: { borderWidth: 1, borderColor: '#999', borderRadius: 6, padding: 10 },
  photo: { gap: 6 },
  image: { width: 120, height: 120 },
});
