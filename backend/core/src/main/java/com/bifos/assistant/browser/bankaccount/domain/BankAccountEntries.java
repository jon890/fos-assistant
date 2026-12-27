package com.bifos.assistant.browser.bankaccount.domain;

import com.bifos.assistant.browser.bankaccount.domain.type.AccountOwner;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;

/**
 * 한 사용자가 저장한 계좌 전부다. 암호문을 푼 동안에만 있고, 번호의 바이트를 혼자 가진다. 다 쓴 쪽이 {@link #wipe()} 로 지운다.
 */
public final class BankAccountEntries {

    /** 사용자마다 저장하는 계좌 수의 상한이다. 모든 칸이 가장 길어도 암호문이 칸에 들어간다. */
    public static final int MAX_ACCOUNTS = 10;
    private static final Set<String> FIELDS = Set.of("id", "owner", "holder", "bank", "nickname", "number");
    private static final int ID_BYTES = 4;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final List<BankAccount> accounts = new ArrayList<>();


    /**
     * 암호문을 푼 JSON 을 읽는다.
     *
     * @throws IllegalArgumentException 모양이 다를 때. 메시지에 값은 없다
     */
    public static BankAccountEntries read(byte[] json) {
        BankAccountEntries entries = new BankAccountEntries();
        try (JsonParser parser = AccountJson.JSON.createParser(json)) {
            AccountJson.require(parser.nextToken() == JsonToken.START_OBJECT && parser.nextToken() == JsonToken.PROPERTY_NAME
                && "accounts".equals(parser.currentName()) && parser.nextToken() == JsonToken.START_ARRAY);
            JsonToken token;
            while ((token = parser.nextToken()) == JsonToken.START_OBJECT) {
                Map<String, byte[]> fields = AccountJson.object(parser, FIELDS);
                AccountJson.require(fields.keySet().equals(FIELDS));
                entries.accounts.add(new BankAccount(text(fields, "id"), AccountOwner.valueOf(text(fields, "owner")), text(fields, "holder"),
                    text(fields, "bank"), text(fields, "nickname"), fields.get("number")));
            }
            AccountJson.require(token == JsonToken.END_ARRAY);
            return entries;
        } catch (JacksonException | IllegalArgumentException ex) {
            entries.wipe();
            throw new IllegalArgumentException("account json is invalid");
        }
    }


    public List<BankAccount> accounts() {
        return List.copyOf(accounts);
    }


    public boolean isEmpty() {
        return accounts.isEmpty();
    }


    public Optional<BankAccount> find(String id) {
        return accounts.stream().filter(account -> account.id().equals(id)).findFirst();
    }


    /** 같은 번호의 계좌다. */
    public Optional<BankAccount> findNumber(byte[] number) {
        return accounts.stream().filter(account -> Arrays.equals(account.number(), number)).findFirst();
    }


    /**
     * 계좌를 더한다. 번호의 바이트는 복사해 담는다.
     *
     * @throws ApiException 상한만큼 있거나 별명이 겹칠 때
     */
    public BankAccount add(AccountOwner owner, String holder, String bank, String nickname, byte[] number) {
        if (accounts.size() >= MAX_ACCOUNTS) {
            throw full();
        }
        requireFree(nickname, null);
        BankAccount added = new BankAccount(newId(), owner, holder, bank, nickname, number.clone());
        accounts.add(added);
        return added;
    }


    /**
     * 같은 {@code id} 의 계좌를 바꾼다. 비어 있는 칸은 그대로 둔다.
     *
     * @throws ApiException 별명이 다른 계좌와 겹칠 때
     */
    public BankAccount change(BankAccount before, AccountOwner owner, String holder, String bank, String nickname, byte[] number) {
        if (nickname != null) {
            requireFree(nickname, before.id());
        }
        BankAccount after = new BankAccount(before.id(), owner == null ? before.owner() : owner, holder == null ? before.holder() : holder,
            bank == null ? before.bank() : bank, nickname == null ? before.nickname() : nickname, (number == null ? before.number() : number).clone());
        accounts.set(accounts.indexOf(before), after);
        before.wipe();
        return after;
    }


    public void remove(BankAccount account) {
        accounts.remove(account);
        account.wipe();
    }


    /** 암호화할 JSON 의 UTF-8 바이트다. 번호를 글로 만들지 않는다. 받은 쪽이 쓴 뒤 지운다. */
    public byte[] json() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JsonGenerator generator = AccountJson.JSON.createGenerator(out)) {
            generator.writeStartObject();
            generator.writeName("accounts");
            generator.writeStartArray();
            for (BankAccount account : accounts) {
                generator.writeStartObject();
                generator.writeStringProperty("id", account.id());
                generator.writeStringProperty("owner", account.owner().name());
                generator.writeStringProperty("holder", account.holder());
                generator.writeStringProperty("bank", account.bank());
                generator.writeStringProperty("nickname", account.nickname());
                generator.writeName("number");
                generator.writeUTF8String(account.number(), 0, account.number().length);
                generator.writeEndObject();
            }
            generator.writeEndArray();
            generator.writeEndObject();
        }
        return out.toByteArray();
    }


    /** 모든 번호를 0 으로 덮는다. */
    public void wipe() {
        accounts.forEach(BankAccount::wipe);
    }


    private void requireFree(String nickname, String ownId) {
        if (accounts.stream().anyMatch(account -> !account.id().equals(ownId) && account.sameNickname(nickname))) {
            throw nicknameTaken();
        }
    }


    public static ApiException full() {
        return new ApiException(ErrorCode.SAVED_ACCOUNT_LIMIT, "계좌는 " + MAX_ACCOUNTS + "개까지 저장할 수 있어요. 하나를 지운 뒤 다시 해 주세요.");
    }


    public static ApiException nicknameTaken() {
        return new ApiException(ErrorCode.SAVED_ACCOUNT_NICKNAME_TAKEN, "같은 별명의 계좌가 이미 있어요. 다른 별명을 적어 주세요.");
    }


    private String newId() {
        byte[] random = new byte[ID_BYTES];
        String id;
        do {
            RANDOM.nextBytes(random);
            id = HexFormat.of().formatHex(random);
        } while (find(id).isPresent());
        return id;
    }


    private static String text(Map<String, byte[]> fields, String field) {
        return new String(fields.get(field), StandardCharsets.UTF_8);
    }


    @Override
    public String toString() {
        return "BankAccountEntries[값 숨김]";
    }
}
