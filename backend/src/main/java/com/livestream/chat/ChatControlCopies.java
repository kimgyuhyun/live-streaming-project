package com.livestream.chat;

import com.livestream.common.error.BusinessException;
import com.livestream.common.error.ErrorCode;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

// 채팅이 메시지마다 읽는 DB 값을 Redis에 복사해 둔 것(사본)이 옛 값으로 남지 않게 하는 순서(PRD chat C4).
// 바꾸는 쪽은 "변경 중" 집합에 자기 번호를 넣고 사본을 지운 뒤 DB를 바꾸고, 끝나면 다시 지우고 번호를 뺀다.
// 읽는 쪽은 사본 자리에 읽기 번호를 적고 DB를 읽어, 그 번호가 그대로 있고 "변경 중"이 비었을 때만 채운다.
// 바꾸는 쪽이 읽기 번호를 지우므로, 바꾸기 전에 시작한 읽기는 아무리 늦어도 채우지 못한다
@Component
public class ChatControlCopies {

    private static final Logger log = LoggerFactory.getLogger(ChatControlCopies.class);

    // KEYS: 사본, 변경 중 집합. ARGV: 이번 변경의 번호. 마무리하지 못한 번호는 10분 뒤 사라진다
    private static final DefaultRedisScript<Long> BEGIN_SCRIPT = new DefaultRedisScript<>("""
            redis.call('SADD', KEYS[2], ARGV[1])
            redis.call('EXPIRE', KEYS[2], 600)
            return redis.call('DEL', KEYS[1])
            """, Long.class);
    private static final DefaultRedisScript<Long> FINISH_SCRIPT = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            return redis.call('SREM', KEYS[2], ARGV[1])
            """, Long.class);

    // 보내기 스크립트 앞에 붙이는 함수. 사본을 표로 돌려주고, 모르면 읽기 번호를 적고 nil을 돌려준다.
    // item이 없는 사본은 모르는 것으로 본다(읽기 번호만 적힌 자리도 그렇다).
    // fromDb는 서버가 DB에서 읽어 실어 온 사본(JSON)이고, 아직 읽지 않았으면 빈 문자열이다
    static final String READ_COPY_LUA = """
            local function read_copy(key, changingKey, readId, fromDb, item)
                local raw = redis.call('GET', key)
                local stored = raw and cjson.decode(raw) or {}
                if stored[item] ~= nil then return stored end
                if fromDb == '' then
                    redis.call('SET', key, cjson.encode({reading=readId}), 'EX', 10)
                    return nil
                end
                if stored.reading == readId and redis.call('SCARD', changingKey) == 0 then
                    redis.call('SET', key, fromDb, 'EX', 600)
                end
                return cjson.decode(fromDb)
            end
            """;

    // 사본 하나와, 그 사본의 값을 바꾸는 중인 변경 번호들이 든 집합
    public record Copy(String key, String changingKey) {

        // 회원 한 명이 채널 하나에서 받는 판정
        public static Copy access(long channelId, long memberId) {
            return new Copy("chat:access:" + channelId + ":" + memberId,
                    "chat:access:changing:" + channelId + ":" + memberId);
        }
    }

    private final StringRedisTemplate redis;
    private final TransactionTemplate transactionTemplate;

    public ChatControlCopies(StringRedisTemplate redis, TransactionTemplate transactionTemplate) {
        this.redis = redis;
        this.transactionTemplate = transactionTemplate;
    }

    // databaseChange를 새 트랜잭션에서 돌린다. 표시를 쓰지 못하면 DB를 바꾸지 않고 CHAT_CONTROL_UNAVAILABLE이다.
    // 이미 열린 트랜잭션에 들어가면 커밋보다 마무리가 먼저 끝나 옛 값이 채워질 수 있어 거부한다
    public <T> T change(Copy copy, Supplier<T> databaseChange) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("chat control change must start outside a transaction");
        }
        String changeId = UUID.randomUUID().toString();
        begin(copy, changeId);
        try {
            return transactionTemplate.execute(transaction -> databaseChange.get());
        } finally {
            finish(copy, changeId);
        }
    }

    private void begin(Copy copy, String changeId) {
        try {
            redis.execute(BEGIN_SCRIPT, List.of(copy.key(), copy.changingKey()), changeId);
        } catch (DataAccessException failure) {
            log.warn("could not mark chat control change {} ({})", copy.key(), failure.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.CHAT_CONTROL_UNAVAILABLE);
        }
    }

    // 실패해도 틀린 값은 쓰이지 않는다. 번호가 남은 동안(최대 10분) 채팅이 사본을 채우지 못하고 DB를 읽을 뿐이다
    private void finish(Copy copy, String changeId) {
        try {
            redis.execute(FINISH_SCRIPT, List.of(copy.key(), copy.changingKey()), changeId);
        } catch (DataAccessException failure) {
            log.warn("could not finish chat control change {} ({})", copy.key(), failure.getClass().getSimpleName());
        }
    }
}
