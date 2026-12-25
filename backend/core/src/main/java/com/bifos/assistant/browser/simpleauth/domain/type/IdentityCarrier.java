package com.bifos.assistant.browser.simpleauth.domain.type;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 저장하는 통신사다. {@code MVNO} 로 끝나면 그 통신사의 알뜰폰이다. 화면마다 「SKT」, 「SK텔레콤」 처럼 다르게 적으므로 화면 글이 아니라 이 값으로 저장하고, 넣을 때 그
 * 화면의 선택지로 바꾼다. 하나로 정할 수 없으면 추측하지 않고 카드로 묻게 한다.
 */
public enum IdentityCarrier {
    SKT,
    KT,
    LGU,
    SKT_MVNO,
    KT_MVNO,
    LGU_MVNO;


    /** 화면의 선택지 글이나 이 값의 이름이 가리키는 통신사다. 통신사가 하나로 정해지지 않으면 빈 값이다. */
    public static Optional<IdentityCarrier> of(String label) {
        String text = label.toUpperCase(Locale.ROOT).replaceAll("\\s", "");
        EnumSet<IdentityCarrier> networks = EnumSet.noneOf(IdentityCarrier.class);
        if (text.contains("SK")) {
            networks.add(SKT);
        }
        if (text.replace("SKT", "").contains("KT")) {
            networks.add(KT);
        }
        if (text.contains("LG")) {
            networks.add(LGU);
        }
        if (networks.size() != 1) {
            return Optional.empty();
        }
        IdentityCarrier network = networks.iterator().next();
        boolean budget = text.contains("알뜰") || text.contains("MVNO");
        return Optional.of(budget ? valueOf(network.name() + "_MVNO") : network);
    }


    /** 화면의 선택지가 가리키는 통신사들이다. */
    public static Set<IdentityCarrier> offeredBy(Collection<String> options) {
        Set<IdentityCarrier> offered = EnumSet.noneOf(IdentityCarrier.class);
        options.forEach(option -> of(option).ifPresent(offered::add));
        return offered;
    }


    /** 이 통신사를 고를 수 있는 화면이 그 알뜰폰도 따로 보이는가. 보이지 않으면 알뜰폰 사용자도 이 통신사를 고른다. 알뜰폰 자신은 언제나 참이다. */
    public boolean distinctIn(Set<IdentityCarrier> offered) {
        return name().endsWith("_MVNO") || offered.contains(valueOf(name() + "_MVNO"));
    }


    /** 저장한 이름을 읽는다. 모르는 이름이면 빈 값이다. */
    public static Optional<IdentityCarrier> fromName(String name) {
        return Arrays.stream(values()).filter(carrier -> carrier.name().equals(name)).findFirst();
    }


    /** 이 통신사를 가리키는 화면의 선택지다. 없거나 둘 이상이면 빈 값이다. */
    public Optional<String> optionIn(List<String> options) {
        List<String> same = options.stream().filter(option -> of(option).filter(this::equals).isPresent()).toList();
        return same.size() == 1 ? Optional.of(same.getFirst()) : Optional.empty();
    }
}
