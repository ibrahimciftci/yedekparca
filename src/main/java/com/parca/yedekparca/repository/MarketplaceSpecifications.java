package com.parca.yedekparca.repository;

import com.parca.yedekparca.entity.*;
import org.springframework.data.jpa.domain.Specification;
import jakarta.persistence.criteria.*;

import java.util.*;
import java.math.BigDecimal;

public final class MarketplaceSpecifications {
    private MarketplaceSpecifications() {
    }

    public static Specification<ProductOffer> offers(String search, ProductCondition condition, Long sellerId, ProductModerationStatus status, Boolean active, boolean publicOnly) {
        return offers(search, null, null, condition, sellerId, status, active, publicOnly);
    }

    public static Specification<ProductOffer> offers(String search, String category, String brand,
                                                       ProductCondition condition, Long sellerId,
                                                       ProductModerationStatus status, Boolean active,
                                                       boolean publicOnly) {
        return (r, q, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (publicOnly) {
                p.add(cb.equal(r.get("moderationStatus"), ProductModerationStatus.APPROVED));
                p.add(cb.isTrue(r.get("active")));
                p.add(cb.equal(r.get("seller").get("status"), SellerStatus.APPROVED));
                p.add(cb.isTrue(r.get("seller").get("profileActive")));
                p.add(cb.isTrue(r.get("seller").get("user").get("active")));
            }
            if (search != null && !search.isBlank()) {
                String s = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                p.add(cb.or(cb.like(cb.lower(r.get("name")), s), cb.like(cb.lower(r.get("brand")), s), cb.like(cb.lower(r.get("oemNumber")), s)));
            }
            if (category != null && !category.isBlank()) {
                p.add(cb.equal(cb.lower(r.get("category")), category.trim().toLowerCase(Locale.ROOT)));
            }
            if (brand != null && !brand.isBlank()) {
                p.add(cb.equal(cb.lower(r.get("brand")), brand.trim().toLowerCase(Locale.ROOT)));
            }
            if (condition != null) p.add(cb.equal(r.get("condition"), condition));
            if (sellerId != null) p.add(cb.equal(r.get("seller").get("id"), sellerId));
            if (status != null) p.add(cb.equal(r.get("moderationStatus"), status));
            if (active != null) p.add(cb.equal(r.get("active"), active));
            return cb.and(p.toArray(Predicate[]::new));
        };
    }

    public static Specification<ProductOffer> publicListings(String search, String category, String brand, String oem,
            BigDecimal minPrice, BigDecimal maxPrice, ProductCondition condition, Long vehicleTypeId,
            Long vehicleBrandId, Long vehicleModelId, Integer modelYear, String engineInfo) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("moderationStatus"), ProductModerationStatus.APPROVED));
            predicates.add(cb.isTrue(root.get("active")));
            predicates.add(cb.equal(root.get("seller").get("status"), SellerStatus.APPROVED));
            predicates.add(cb.isTrue(root.get("seller").get("profileActive")));
            predicates.add(cb.isTrue(root.get("seller").get("user").get("active")));
            if (search != null && !search.isBlank()) {
                String value = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(cb.like(cb.lower(root.get("name")), value), cb.like(cb.lower(root.get("brand")), value),
                        cb.like(cb.lower(root.get("oemNumber")), value), cb.like(cb.lower(root.get("description")), value),
                        cb.like(cb.lower(root.get("offerDescription")), value)));
            }
            if (category != null && !category.isBlank()) predicates.add(cb.equal(cb.lower(root.get("category")), category.trim().toLowerCase(Locale.ROOT)));
            if (brand != null && !brand.isBlank()) predicates.add(cb.equal(cb.lower(root.get("brand")), brand.trim().toLowerCase(Locale.ROOT)));
            if (oem != null && !oem.isBlank()) predicates.add(cb.like(cb.lower(root.get("oemNumber")), "%" + oem.trim().toLowerCase(Locale.ROOT) + "%"));
            if (minPrice != null) predicates.add(cb.greaterThanOrEqualTo(root.get("price"), minPrice));
            if (maxPrice != null) predicates.add(cb.lessThanOrEqualTo(root.get("price"), maxPrice));
            if (condition != null) predicates.add(cb.equal(root.get("condition"), condition));
            if (vehicleTypeId != null || vehicleBrandId != null || vehicleModelId != null || modelYear != null || (engineInfo != null && !engineInfo.isBlank())) {
                Subquery<Long> matching = query.subquery(Long.class);
                Root<ProductVehicleCompatibility> fitment = matching.from(ProductVehicleCompatibility.class);
                Join<ProductVehicleCompatibility, VehicleModel> model = fitment.join("model", JoinType.LEFT);
                List<Predicate> fitmentPredicates = new ArrayList<>();
                Predicate sameOffer = cb.equal(fitment.get("offer").get("id"), root.get("id"));
                Predicate sameLegacyCatalog = cb.and(cb.isNotNull(root.get("catalogProduct")), cb.isNull(fitment.get("offer")), cb.equal(fitment.get("catalogProduct").get("id"), root.get("catalogProduct").get("id")));
                fitmentPredicates.add(cb.or(sameOffer, sameLegacyCatalog));
                if (vehicleModelId != null) fitmentPredicates.add(cb.equal(model.get("id"), vehicleModelId));
                if (vehicleBrandId != null) fitmentPredicates.add(cb.equal(model.get("brand").get("id"), vehicleBrandId));
                if (vehicleTypeId != null) fitmentPredicates.add(cb.equal(model.join("types", JoinType.LEFT).get("id"), vehicleTypeId));
                if (modelYear != null) fitmentPredicates.add(cb.and(cb.lessThanOrEqualTo(fitment.get("yearFrom"), modelYear), cb.greaterThanOrEqualTo(fitment.get("yearTo"), modelYear)));
                if (engineInfo != null && !engineInfo.isBlank()) fitmentPredicates.add(cb.like(cb.lower(fitment.get("engineInfo")), "%" + engineInfo.trim().toLowerCase(Locale.ROOT) + "%"));
                matching.select(fitment.get("id")).where(cb.and(fitmentPredicates.toArray(Predicate[]::new)));
                predicates.add(cb.exists(matching));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
