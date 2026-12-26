package com.bifos.assistant.chat.modelchoice.application.dto;

import com.bifos.assistant.model.domain.type.ModelTier;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 맡기며 고를 수 있는 단계다. 한 범주의 채운 단계만 낮은 것부터 담는다.
 *
 * @param own 맡기는 쪽이 도는 단계. 모르면 null 이다
 * @param tiers 채운 단계. 고를 수 있는 단계가 없으면 비었다
 */
public record OfferedTiers(ModelTier own, List<Offer> tiers) {

    /** @param model 사용자에게 보이는 모델 이름. 모델을 비운 옛 정의면 null 이다 */
    public record Offer(ModelTier tier, String model) {

        private String text() {
            return model == null ? tier.name() : tier.name() + "(" + model + ")";
        }
    }


    public OfferedTiers {
        tiers = List.copyOf(tiers);
    }


    public boolean isEmpty() {
        return tiers.isEmpty();
    }


    public boolean offers(ModelTier tier) {
        return tiers.stream().anyMatch(offer -> offer.tier() == tier);
    }


    /** 모델에게 보일 {@code INSTANT(모델), HIGH(모델)} 꼴이다. provider 는 넣지 않는다. */
    public String describe() {
        return tiers.stream().map(Offer::text).collect(Collectors.joining(", "));
    }
}
