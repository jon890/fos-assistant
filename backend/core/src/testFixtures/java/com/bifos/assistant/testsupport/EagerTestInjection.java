package com.bifos.assistant.testsupport;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.DependencyDescriptor;
import org.springframework.beans.factory.support.AutowireCandidateResolver;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/**
 * 검사 인스턴스에 주입하는 저장소는 지연 프록시 없이 실제 빈을 준다.
 *
 * <p>검사 설정은 저장소를 처음 쓸 때 만든다(bootstrap-mode=lazy). 그러면 Spring Data 가 저장소를 받는 자리마다 지연 프록시를 준다.
 * 검사가 {@code @Autowired} 로 받은 Mockito spy 저장소도 프록시가 되어 {@code verify}, {@code inOrder} 가
 * {@code NotAMockException} 을 냈다. 그래서 주입받는 쪽이 빈이 아닌 자리(검사 인스턴스)에는 지연 프록시를 만들지 않는다.
 * 빈이 받는 자리는 그대로 지연 프록시다.
 */
final class EagerTestInjection implements AutowireCandidateResolver {
    private final AutowireCandidateResolver delegate;
    private final ConfigurableListableBeanFactory beanFactory;


    private EagerTestInjection(AutowireCandidateResolver delegate, ConfigurableListableBeanFactory beanFactory) {
        this.delegate = delegate;
        this.beanFactory = beanFactory;
    }


    static BeanFactoryPostProcessor install() {
        return factory -> {
            if (factory instanceof DefaultListableBeanFactory listable) {
                listable.setAutowireCandidateResolver(
                    new EagerTestInjection(listable.getAutowireCandidateResolver(), factory));
            }
        };
    }


    private boolean intoTestInstance(DependencyDescriptor descriptor) {
        return beanFactory.getBeanNamesForType(descriptor.getMember().getDeclaringClass(), true, false).length == 0;
    }


    @Override
    public @Nullable Object getLazyResolutionProxyIfNecessary(DependencyDescriptor descriptor, @Nullable String beanName) {
        return intoTestInstance(descriptor) ? null : delegate.getLazyResolutionProxyIfNecessary(descriptor, beanName);
    }


    @Override
    public @Nullable Class<?> getLazyResolutionProxyClass(DependencyDescriptor descriptor, @Nullable String beanName) {
        return intoTestInstance(descriptor) ? null : delegate.getLazyResolutionProxyClass(descriptor, beanName);
    }


    @Override
    public boolean isAutowireCandidate(BeanDefinitionHolder holder, DependencyDescriptor descriptor) {
        return delegate.isAutowireCandidate(holder, descriptor);
    }


    @Override
    public boolean isRequired(DependencyDescriptor descriptor) {
        return delegate.isRequired(descriptor);
    }


    @Override
    public boolean hasQualifier(DependencyDescriptor descriptor) {
        return delegate.hasQualifier(descriptor);
    }


    @Override
    public @Nullable String getSuggestedName(DependencyDescriptor descriptor) {
        return delegate.getSuggestedName(descriptor);
    }


    @Override
    public @Nullable Object getSuggestedValue(DependencyDescriptor descriptor) {
        return delegate.getSuggestedValue(descriptor);
    }


    @Override
    public AutowireCandidateResolver cloneIfNecessary() {
        return new EagerTestInjection(delegate.cloneIfNecessary(), beanFactory);
    }
}
