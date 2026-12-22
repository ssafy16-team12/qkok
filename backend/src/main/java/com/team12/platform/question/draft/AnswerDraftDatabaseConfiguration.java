package com.team12.platform.question.draft;

import javax.sql.DataSource;

import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.boot.autoconfigure.SpringBootVFS;
import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import com.zaxxer.hikari.HikariDataSource;

/**
 * AI 답변 초안 저장소(MySQL)와 MyBatis 구성. MySQL 빈은 기본 후보에서 빼서 PostgreSQL의 자동 구성(DataSource,
 * JdbcClient, 트랜잭션 관리자, Flyway)이 그대로 유지되게 한다. 초안은 한 행 INSERT라 별도 트랜잭션 관리자 없이 자동 커밋한다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.answer-draft", name = "enabled", havingValue = "true")
class AnswerDraftDatabaseConfiguration {
	static final String DATA_SOURCE = "answerDraftDataSource";

	@Bean(name = DATA_SOURCE, defaultCandidate = false)
	@ConfigurationProperties("qkok.answer-draft.datasource")
	HikariDataSource answerDraftDataSource() {
		return DataSourceBuilder.create().type(HikariDataSource.class).build();
	}

	@Bean(defaultCandidate = false)
	SqlSessionFactory answerDraftSqlSessionFactory(
		@Qualifier(DATA_SOURCE)
		DataSource dataSource) throws Exception {
		var factory = new SqlSessionFactoryBean();
		factory.setDataSource(dataSource);
		factory.setVfs(SpringBootVFS.class);
		factory.setMapperLocations(
			new PathMatchingResourcePatternResolver().getResources("classpath*:mybatis/answer-draft/*.xml"));
		return factory.getObject();
	}

	/**
	 * 기본 DB 상태 점검은 DataSource를 모두 검사해 MySQL이 멈추면 API 전체가 DOWN이 된다. 초안 기록은 부가 기능이라
	 * 같은 이름의 빈으로 자동 구성을 대신해 기본 후보인 PostgreSQL만 검사한다.
	 */
	@Bean
	DataSourceHealthIndicator dbHealthIndicator(DataSource dataSource) {
		return new DataSourceHealthIndicator(dataSource);
	}

	/** 패키지 스캔 대신 Mapper 하나만 등록해 같은 패키지의 다른 인터페이스가 Mapper로 잡히지 않게 한다. */
	@Bean
	MapperFactoryBean<AnswerDraftMapper> answerDraftMapper(
		@Qualifier("answerDraftSqlSessionFactory")
		SqlSessionFactory sqlSessionFactory) {
		var mapper = new MapperFactoryBean<>(AnswerDraftMapper.class);
		mapper.setSqlSessionFactory(sqlSessionFactory);
		return mapper;
	}

	/** PostgreSQL과 같은 정책: api 역할에서 FLYWAY_ENABLED=true일 때만 마이그레이션한다. */
	@Bean(defaultCandidate = false, initMethod = "migrate")
	@ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "true")
	Flyway answerDraftFlyway(
		@Qualifier(DATA_SOURCE)
		DataSource dataSource) {
		return Flyway.configure().dataSource(dataSource).locations("classpath:db/mysql").load();
	}
}
