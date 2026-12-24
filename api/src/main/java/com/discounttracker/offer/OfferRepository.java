package com.discounttracker.offer;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * 판독 파이프라인이 내놓은 export.json을 읽어 메모리에 들고 있는다.
 *
 * <p>DB가 없다 — 데이터가 100건 남짓이고 하루 몇 번 갱신되는 게 전부라
 * 파일 하나를 통째로 읽는 걸로 충분하다. 대신 {@link #reload()}로 재시작
 * 없이 갈아끼울 수 있어야 해서, 배포 환경에서는 jar 밖의 파일 경로를
 * 가리킨다(ADR-001).
 */
@Component
public class OfferRepository {

    private static final Logger log = LoggerFactory.getLogger(OfferRepository.class);

    private final Resource source;
    // 트래커(별도 레포, 별도 self-hosted 배포)가 export.json에 새 필드를
    // 얹어 먼저 push되면, 이 API가 그 필드를 아직 모르는 채로 reload가
    // 불려도 되게 unknown property를 무시한다 — 기본값(엄격 모드)이면
    // UnrecognizedPropertyException으로 reload 전체가 500 나서 트래커
    // 배포 워크플로가 실패했다(channel/badge/soldOut 필드 추가 때 세 번
    // 재현, 2026-08-01~08-03). 새 필드값은 API가 따라잡을 때까지 그냥
    // 비어 보이는 정도의 대가라 감수할 만하다.
    private final ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private volatile List<OfferRecord> cache = List.of();
    /** 파일을 한 번이라도 성공해서 읽었는가. 목록이 비었는지가 아니라 읽었는지를 본다(`[]`도 정상 읽기). */
    private volatile boolean loaded = false;

    public OfferRepository(@Value("${discount.export-path}") Resource source) {
        this.source = source;
    }

    public void reload() {
        if (!source.exists()) {
            if (loaded) {
                // 이미 읽은 목록이 있는데 파일이 사라졌다. 비우면 화면이 조용히 텅 빈다. 직전 목록을 지키고 실패로 알린다(#538).
                log.error("export.json이 없다 — 직전 목록 {}건을 유지한다. source={}", cache.size(), source);
                throw new IllegalStateException("export.json이 없다");
            }
            // 시작 때는 빈 목록으로 뜬다. 조용히 비우면 경로를
            // 잘못 잡았을 때 이걸 못 알아채고 데이터 문제로 오해한다.
            log.warn("export.json이 없다 — 빈 목록으로 시작한다. source={}", source);
            cache = List.of();
            return;
        }
        try (InputStream in = source.getInputStream()) {
            cache = List.of(mapper.readValue(in, OfferRecord[].class));
            loaded = true;
            log.info("export.json 로드 완료 — {}건, source={}", cache.size(), source);
        } catch (IOException | JacksonException e) {
            // 여기서 로그를 남기지 않으면 무엇이 왜 깨졌는지가 사라진다.
            // 실측: 사람이 편집한 export.json에 "soldOut": null이 들어와
            // reload 전체가 깨졌는데(2026-08-04) 화면이 안 나와서야 알았다.
            log.error("export.json 읽기 실패 — source={}", source, e);
            throw new IllegalStateException("export.json 읽기 실패", e);
        }
    }

    public List<OfferRecord> findAll() {
        return cache;
    }
}
