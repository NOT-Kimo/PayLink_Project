package com.paylink.biller.infrastructure;

import static com.paylink.biller.domain.CatalogStore.Status.ACTIVE;

import com.paylink.biller.domain.CatalogException;
import com.paylink.biller.domain.CatalogStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.stereotype.Repository;

@Repository
class JpaCatalogStore implements CatalogStore {

  private static final String SERVICE_WITH_FIELDS =
      "SELECT s FROM BillerServiceEntity s JOIN FETCH s.biller b LEFT JOIN FETCH s.fields ";

  private final EntityManager entities;

  JpaCatalogStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  public List<Biller> activeBillers() {
    return entities
        .createQuery(
            "SELECT b FROM BillerEntity b WHERE b.status = :active ORDER BY b.code",
            BillerEntity.class)
        .setParameter("active", ACTIVE)
        .getResultList()
        .stream()
        .map(BillerEntity::snapshot)
        .toList();
  }

  @Override
  public Optional<Biller> findBiller(String code) {
    return Optional.ofNullable(billerByCode(code).getSingleResultOrNull())
        .map(BillerEntity::snapshot);
  }

  @Override
  public Optional<Biller> lockBiller(String code) {
    return Optional.ofNullable(
            billerByCode(code).setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull())
        .map(BillerEntity::snapshot);
  }

  @Override
  public List<ServiceDefinition> activeServices(UUID billerId) {
    return entities
        .createQuery(
            SERVICE_WITH_FIELDS
                + "WHERE b.id = :billerId AND b.status = :active AND s.status = :active "
                + "ORDER BY s.code",
            BillerServiceEntity.class)
        .setParameter("billerId", billerId)
        .setParameter("active", ACTIVE)
        .getResultList()
        .stream()
        .map(BillerServiceEntity::snapshot)
        .toList();
  }

  @Override
  public Optional<ServiceDefinition> findService(String billerCode, String serviceCode) {
    return Optional.ofNullable(
            entities
                .createQuery(
                    SERVICE_WITH_FIELDS + "WHERE b.code = :billerCode AND s.code = :serviceCode",
                    BillerServiceEntity.class)
                .setParameter("billerCode", billerCode)
                .setParameter("serviceCode", serviceCode)
                .getSingleResultOrNull())
        .map(BillerServiceEntity::snapshot);
  }

  @Override
  public Optional<ServiceDefinition> findService(UUID serviceId) {
    return Optional.ofNullable(
            entities
                .createQuery(
                    SERVICE_WITH_FIELDS + "WHERE s.id = :serviceId", BillerServiceEntity.class)
                .setParameter("serviceId", serviceId)
                .getSingleResultOrNull())
        .map(BillerServiceEntity::snapshot);
  }

  @Override
  public void insert(Biller biller) {
    insert(
        new BillerEntity(biller), "billers_code_unique", "A biller with that code already exists");
  }

  @Override
  public void update(Biller biller) {
    entities.find(BillerEntity.class, biller.id()).apply(biller);
    entities.flush();
  }

  @Override
  public void insert(ServiceDefinition service) {
    BillerEntity biller = entities.getReference(BillerEntity.class, service.biller().id());
    insert(
        new BillerServiceEntity(biller, service),
        "biller_services_code_unique",
        "A service with that code already exists for this biller");
  }

  @Override
  public void update(ServiceDefinition service) {
    entities.find(BillerServiceEntity.class, service.id()).apply(service);
    entities.flush();
  }

  private TypedQuery<BillerEntity> billerByCode(String code) {
    return entities
        .createQuery("SELECT b FROM BillerEntity b WHERE b.code = :code", BillerEntity.class)
        .setParameter("code", code);
  }

  private void insert(Object entity, String uniqueConstraint, String conflictMessage) {
    try {
      entities.persist(entity);
      entities.flush();
    } catch (ConstraintViolationException exception) {
      if (uniqueConstraint.equals(exception.getConstraintName())) {
        throw new CatalogException(
            CatalogException.Code.CATALOG_CONFLICT, conflictMessage, exception);
      }
      throw exception;
    }
  }
}
