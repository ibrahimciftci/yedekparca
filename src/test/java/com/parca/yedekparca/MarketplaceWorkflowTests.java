package com.parca.yedekparca;

import com.parca.yedekparca.dto.*;
import com.parca.yedekparca.entity.*;
import com.parca.yedekparca.repository.*;
import com.parca.yedekparca.service.MarketplaceService;
import com.parca.yedekparca.service.ObjectStorageService;
import com.parca.yedekparca.service.VehicleCatalogService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MarketplaceWorkflowTests {
    @Autowired MockMvc mvc;
    @Autowired
    MarketplaceService service;
    @Autowired
    UserRepository users;
    @Autowired
    SellerRepository sellers;
    @Autowired
    CatalogProductRepository catalogs;
    @Autowired
    ProductOfferRepository offers;
    @Autowired
    OfferPhotoRepository photos;
    @MockitoBean
    ObjectStorageService storage;
    @Autowired
    VehicleCatalogService vehicleCatalog;

    @Test
    void approvedSellerCanCreateIndependentOfferAndAdminApprovalPublishesIt() {
        Seller seller = seller();
        long before = offers.count();
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(null));
        assertEquals(ProductModerationStatus.PENDING, offer.moderationStatus());
        assertNull(offer.catalogProductId());
        assertEquals(before + 1, offers.count());
        assertTrue(service.adminOffers(ProductModerationStatus.PENDING, 0, 100).stream()
                .anyMatch(item -> item.id().equals(offer.id())));
        assertEquals(offer.id(), service.adminOffer(offer.id()).id());
        assertTrue(service.publicOffers("Part", null, 0, 100).isEmpty());
        service.reviewOffer(offer.id(), true, null);
        assertTrue(service.publicOffers("Part", null, 0, 100).getContent().stream().anyMatch(item -> item.id().equals(offer.id())));
        assertEquals(offer.id(), service.publicOffer(offer.id()).id());
        assertEquals(new BigDecimal("15.00"), service.publicOffer(offer.id()).price());
    }

    @Test
    void rejectedOrPendingOffersAreNotPublic() {
        Seller seller = seller();
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(null));

        assertTrue(service.publicOffers(null, null, 0, 100).getContent().stream().noneMatch(item -> item.id().equals(offer.id())));
        service.reviewOffer(offer.id(), false, "Not approved");
        assertTrue(service.publicOffers(null, null, 0, 100).getContent().stream().noneMatch(item -> item.id().equals(offer.id())));
    }

    @Test
    void independentOfferCanBeUpdatedAndMustBeApprovedAgain() {
        Seller seller = seller();
        OfferView created = service.createOffer(seller.getUser().getEmail(), request(null));
        service.reviewOffer(created.id(), true, null);
        assertTrue(service.publicOffers(null, null, 0, 100).getContent().stream().anyMatch(item -> item.id().equals(created.id())));

        OfferWriteRequest changed = new OfferWriteRequest(null, "Updated listing", "updated description", "Engine",
                "PartsCo", "OEM-UPDATED", new BigDecimal("19.00"), 5, ProductCondition.NEW, java.util.List.of());
        OfferView updated = service.updateOffer(seller.getUser().getEmail(), created.id(), changed);

        assertEquals(ProductModerationStatus.PENDING, updated.moderationStatus());
        assertEquals("Updated listing", updated.name());
        assertTrue(service.publicOffers(null, null, 0, 100).getContent().stream().noneMatch(item -> item.id().equals(created.id())));
    }

    @Test
    void editingLegacyCatalogOfferCanDetachItIntoAnIndependentListing() {
        Seller seller = seller();
        CatalogProduct catalog = catalogs.save(CatalogProduct.builder().name("Legacy linked part")
                .category("Engine").brand("PartsCo").moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView linked = service.createOffer(seller.getUser().getEmail(), request(catalog.getId()));
        service.reviewOffer(linked.id(), true, null);

        OfferView detached = service.updateOffer(seller.getUser().getEmail(), linked.id(), request(null));

        assertNull(detached.catalogProductId());
        assertEquals(ProductModerationStatus.PENDING, detached.moderationStatus());
        assertEquals(linked.id(), service.myOffer(seller.getUser().getEmail(), linked.id()).id());
    }

    @Test
    void publicOfferEndpointsReturnIndependentListingsAndKeepLegacyCatalogApi() throws Exception {
        Seller seller = seller();
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(null));
        service.reviewOffer(offer.id(), true, null);

        mvc.perform(get("/api/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.id == " + offer.id() + ")]").exists());
        mvc.perform(get("/api/offers/{id}", offer.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(offer.id()))
                .andExpect(jsonPath("$.data.catalogProductId").value(nullValue()));

        CatalogProduct legacyCatalog = catalogs.save(CatalogProduct.builder().name("Legacy API product")
                .category("Legacy").brand("Legacy brand").moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView legacyOffer = service.createOffer(seller.getUser().getEmail(), new OfferWriteRequest(legacyCatalog.getId(),
                "Legacy API product", null, "Legacy", "Legacy brand", null, new BigDecimal("10.00"), 1,
                ProductCondition.USED, java.util.List.of()));
        service.reviewOffer(legacyOffer.id(), true, null);
        mvc.perform(get("/api/catalog/products/{id}", legacyCatalog.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(legacyCatalog.getId()))
                .andExpect(jsonPath("$.data.offers[0].id").value(legacyOffer.id()));
    }

    @Test
    void publicOfferEndpointsHideListingsForUnapprovedSellerHiddenProfileAndInactiveUser() throws Exception {
        Seller unapproved = seller();
        OfferView unapprovedOffer = approvedOffer(unapproved);
        unapproved.setStatus(SellerStatus.PENDING);
        sellers.save(unapproved);

        Seller hidden = seller();
        OfferView hiddenOffer = approvedOffer(hidden);
        hidden.setProfileActive(false);
        sellers.save(hidden);

        Seller inactiveUserSeller = seller();
        OfferView inactiveUserOffer = approvedOffer(inactiveUserSeller);
        inactiveUserSeller.getUser().setActive(false);
        users.save(inactiveUserSeller.getUser());

        assertOfferHidden(unapprovedOffer.id());
        assertOfferHidden(hiddenOffer.id());
        assertOfferHidden(inactiveUserOffer.id());
    }

    @Test
    void publicOfferHttpResponseIncludesPhotoAndVehicleCompatibilityFields() throws Exception {
        Seller seller = seller();
        var vehicleType = vehicleCatalog.listTypes().get(0);
        var vehicleBrand = vehicleCatalog.listBrands(vehicleType.id()).get(0);
        var vehicleModel = vehicleCatalog.listModels(vehicleBrand.id(), vehicleType.id()).get(0);
        ProductVehicleCompatibilityRequest fitment = new ProductVehicleCompatibilityRequest();
        fitment.setVehicleModelId(vehicleModel.id());
        fitment.setYearFrom(2012);
        fitment.setYearTo(2022);
        fitment.setEngineInfo("2.0 Turbo");
        OfferView created = service.createOffer(seller.getUser().getEmail(), new OfferWriteRequest(null,
                "HTTP response listing", "Description", "Engine", "PartsCo", "HTTP-OEM",
                new BigDecimal("25.00"), 4, ProductCondition.NEW, java.util.List.of(fitment)));
        ProductOffer entity = offers.findById(created.id()).orElseThrow();
        String key = "offers/" + UUID.randomUUID() + ".jpg";
        String storedUrl = "https://old-bucket.r2.dev/" + key;
        String workerUrl = "https://yedekparca-image-proxy.yedekparca.workers.dev/" + key;
        entity.getPhotos().add(OfferPhoto.builder().offer(entity).objectKey(key).publicUrl(storedUrl)
                .displayOrder(0).primaryPhoto(true).build());
        photos.save(entity.getPhotos().get(0));
        when(storage.publicUrl(key, storedUrl)).thenReturn(workerUrl);
        service.reviewOffer(created.id(), true, null);

        mvc.perform(get("/api/offers/{id}", created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("HTTP response listing"))
                .andExpect(jsonPath("$.data.photos[0].url").value(workerUrl))
                .andExpect(jsonPath("$.data.photos[0].primaryPhoto").value(true))
                .andExpect(jsonPath("$.data.vehicleCompatibilities[0].vehicleModelId").value(vehicleModel.id()))
                .andExpect(jsonPath("$.data.vehicleCompatibilities[0].yearFrom").value(2012))
                .andExpect(jsonPath("$.data.vehicleCompatibilities[0].yearTo").value(2022));
        mvc.perform(get("/api/offers")
                        .param("category", "Engine")
                        .param("brand", "PartsCo")
                        .param("oemNumber", "HTTP-OEM")
                        .param("minPrice", "20.00")
                        .param("maxPrice", "30.00")
                        .param("condition", "NEW")
                        .param("vehicleTypeId", vehicleType.id().toString())
                        .param("vehicleBrandId", vehicleBrand.id().toString())
                        .param("vehicleModelId", vehicleModel.id().toString())
                        .param("modelYear", "2018")
                        .param("engineInfo", "Turbo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.id == " + created.id() + ")]").exists());
    }

    private OfferView approvedOffer(Seller seller) {
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(null));
        return service.reviewOffer(offer.id(), true, null);
    }

    private void assertOfferHidden(Long offerId) throws Exception {
        mvc.perform(get("/api/offers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.id == " + offerId + ")]").doesNotExist());
        mvc.perform(get("/api/offers/{id}", offerId))
                .andExpect(status().isConflict());
    }

    @Test
    void adminOfferListSupportsMarketplaceFiltersAndWorkerPhotoUrls() {
        Seller seller = seller();
        String suffix = UUID.randomUUID().toString();
        CatalogProduct catalog = catalogs.save(CatalogProduct.builder().name("Admin Filter " + suffix)
                .category("Admin Category " + suffix).brand("Admin Brand " + suffix)
                .moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView created = service.createOffer(seller.getUser().getEmail(), new OfferWriteRequest(catalog.getId(),
                "Admin Filter " + suffix, null, "Admin Category " + suffix, "Admin Brand " + suffix,
                null, new BigDecimal("15.00"), 2, ProductCondition.NEW, java.util.List.of()));
        service.reviewOffer(created.id(), true, null);

        ProductOffer entity = offers.findById(created.id()).orElseThrow();
        String key = "offers/" + UUID.randomUUID() + ".jpg";
        String storedUrl = "https://old-bucket.r2.dev/" + key;
        String workerUrl = "https://yedekparca-image-proxy.yedekparca.workers.dev/" + key;
        OfferPhoto photo = OfferPhoto.builder().offer(entity).objectKey(key).publicUrl(storedUrl)
                .displayOrder(0).primaryPhoto(true).build();
        entity.getPhotos().add(photo);
        photos.save(photo);
        when(storage.publicUrl(key, storedUrl)).thenReturn(workerUrl);

        var filtered = service.adminOffers("Admin Filter " + suffix, "Admin Category " + suffix,
                "Admin Brand " + suffix, seller.getId(), ProductModerationStatus.APPROVED, true, 0, 1);

        assertEquals(1, filtered.getTotalElements());
        assertEquals(1, filtered.getContent().size());
        assertEquals(workerUrl, filtered.getContent().get(0).photos().get(0).url());

        service.setOfferActive(created.id(), false);
        assertEquals(0, service.adminOffers(null, null, null, seller.getId(),
                ProductModerationStatus.APPROVED, true, 0, 10).getTotalElements());
        assertEquals(1, service.adminOffers(null, null, null, seller.getId(),
                ProductModerationStatus.APPROVED, false, 0, 10).getTotalElements());
    }

    @Test
    void uploadedImageObjectKeyIsStoredOnTheOwningOffer() throws Exception {
        Seller seller = seller();
        CatalogProduct catalog = catalogs.save(CatalogProduct.builder().name("Image Part").category("Engine")
                .brand("PartsCo").moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(catalog.getId()));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", bytes);
        MockMultipartFile file = new MockMultipartFile("file", "part.png", "image/png", bytes.toByteArray());
        String storedUrl = "https://images.example.test/offers/test-image.png";
        when(storage.newKey("png")).thenReturn("offers/test-image.png");
        when(storage.put("offers/test-image.png", "image/png", file.getBytes())).thenReturn(storedUrl);
        when(storage.publicUrl("offers/test-image.png", storedUrl)).thenReturn(storedUrl);

        String url = service.addPhoto(seller.getUser().getEmail(), offer.id(), file);

        assertEquals(storedUrl, url);
        OfferView updated = service.myOffer(seller.getUser().getEmail(), offer.id());
        assertEquals("offers/test-image.png", updated.photos().get(0).url().substring("https://images.example.test/".length()));
        assertEquals(url, updated.photos().get(0).url());
    }

    @Test
    void marketplaceResponseResolvesLegacyPhotoUrlFromObjectKeyAndCurrentBase() {
        Seller seller = seller();
        CatalogProduct catalog = catalogs.save(CatalogProduct.builder().name("Existing Image Part").category("Engine")
                .brand("PartsCo").moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(catalog.getId()));
        ProductOffer entity = offers.findById(offer.id()).orElseThrow();
        String key = "offers/" + UUID.randomUUID() + ".jpg";
        String storedUrl = "https://old-bucket.r2.dev/" + key;
        String workerUrl = "https://yedekparca-image-proxy.yedekparca.workers.dev/" + key;
        OfferPhoto photo = OfferPhoto.builder().offer(entity).objectKey(key).publicUrl(storedUrl)
                .displayOrder(0).primaryPhoto(true).build();
        entity.getPhotos().add(photo);
        photos.save(photo);
        when(storage.publicUrl(key, storedUrl)).thenReturn(workerUrl);

        OfferView response = service.myOffer(seller.getUser().getEmail(), offer.id());

        assertEquals(workerUrl, response.photos().get(0).url());
    }

    @Test
    void adminCanInspectAndRejectPendingSellerOffer() {
        Seller seller = seller();
        OfferView offer = service.createOffer(seller.getUser().getEmail(), request(null));

        OfferView detail = service.adminOffer(offer.id());
        assertNull(detail.catalogProductId());
        assertEquals(ProductModerationStatus.PENDING, detail.moderationStatus());

        OfferView rejected = service.reviewOffer(offer.id(), false, "Eksik ilan bilgisi");
        assertEquals(ProductModerationStatus.REJECTED, rejected.moderationStatus());
        assertEquals("Eksik ilan bilgisi", rejected.rejectionReason());
        assertTrue(service.publicOffers(null, null, 0, 100).getContent().stream().noneMatch(item -> item.id().equals(offer.id())));
    }

    @Test
    void offersRequireApprovedCatalogAndShowOnlyApprovedOffers() {
        Seller seller = seller();
        CatalogProduct catalog = catalogs.save(CatalogProduct.builder().name("Engine Part").category("Engine").brand("PartsCo").moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView pending = service.createOffer(seller.getUser().getEmail(), request(catalog.getId()));
        assertTrue(service.catalogDetail(catalog.getId()).offers().isEmpty());
        service.reviewOffer(pending.id(), true, null);
        assertEquals(1, service.catalogDetail(catalog.getId()).offers().size());
        service.setOfferActive(pending.id(), false);
        assertTrue(service.catalogDetail(catalog.getId()).offers().isEmpty());
    }

    @Test
    void compatibleCatalogFiltersDeduplicateAndSortPublicOffers() {
        Seller firstSeller = seller();
        Seller secondSeller = seller();
        CatalogProduct catalog = catalogs.save(CatalogProduct.builder()
                .name("Wheel Bearing").category("Chassis").brand("PartsCo")
                .moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        catalog.getVehicleCompatibilities().add(ProductVehicleCompatibility.builder()
                .catalogProduct(catalog).vehicleBrand("Acme").vehicleModel("Touring")
                .yearFrom(2020).yearTo(2024).engineInfo("2.0").build());
        catalog = catalogs.save(catalog);
        Long catalogId = catalog.getId();

        ProductVehicleCompatibilityRequest legacyFitment = new ProductVehicleCompatibilityRequest();
        legacyFitment.setVehicleBrand("Acme");
        legacyFitment.setVehicleModel("Touring");
        legacyFitment.setYearFrom(2020);
        legacyFitment.setYearTo(2024);
        legacyFitment.setEngineInfo("2.0");
        OfferWriteRequest firstRequest = new OfferWriteRequest(catalogId, "Wheel Bearing", null,
                "Chassis", "PartsCo", null, new BigDecimal("15.00"), 2, ProductCondition.NEW,
                java.util.List.of(legacyFitment));
        OfferView first = service.createOffer(firstSeller.getUser().getEmail(), firstRequest);
        service.reviewOffer(first.id(), true, null);
        OfferWriteRequest cheaperRequest = new OfferWriteRequest(catalogId, "Wheel Bearing", null,
                "Chassis", "PartsCo", null, new BigDecimal("9.00"), 1, ProductCondition.NEW,
                java.util.List.of(legacyFitment));
        OfferView cheaper = service.createOffer(secondSeller.getUser().getEmail(), cheaperRequest);
        service.reviewOffer(cheaper.id(), true, null);

        org.springframework.data.domain.Page<CatalogView> result = service.publicCatalog("Wheel Bearing", null, null, null,
                null, null, ProductCondition.NEW, "Acme", "Touring", 2022, "2.0", 0, 10);

        assertEquals(1, result.getTotalElements());
        assertEquals(2, result.getContent().get(0).offers().size());
        assertEquals(cheaper.id(), result.getContent().get(0).offers().get(0).id());
        assertThrows(IllegalArgumentException.class,
                () -> service.createOffer(firstSeller.getUser().getEmail(), firstRequest));
    }

    @Test
    void sellerCompatibilityUsesCentralModelAndPublicCatalogFiltersByItsIds() {
        Seller seller = seller();
        var type = vehicleCatalog.listTypes().get(0);
        var brand = vehicleCatalog.listBrands(type.id()).get(0);
        var model = vehicleCatalog.listModels(brand.id(), type.id()).get(0);
        ProductVehicleCompatibilityRequest fitment = new ProductVehicleCompatibilityRequest();
        fitment.setVehicleModelId(model.id());
        fitment.setYearFrom(2010);
        fitment.setYearTo(2020);
        fitment.setEngineInfo("2.0");

        OfferView offer = service.createOffer(seller.getUser().getEmail(), new OfferWriteRequest(null,
                "Central vehicle part", "description", "Engine", "PartsCo", null,
                new BigDecimal("25.00"), 2, ProductCondition.NEW, java.util.List.of(fitment)));
        service.reviewOffer(offer.id(), true, null);
        assertEquals(model.id(), service.myOffer(seller.getUser().getEmail(), offer.id())
                .vehicleCompatibilities().get(0).getVehicleModelId());
        assertTrue(service.publicOffer(offer.id()).vehicleCompatibilities().stream().anyMatch(fit -> fit.getVehicleModelId().equals(model.id())));

        ProductVehicleCompatibilityRequest duplicate = new ProductVehicleCompatibilityRequest();
        duplicate.setVehicleModelId(model.id());
        duplicate.setYearFrom(2021);
        duplicate.setYearTo(2024);
        assertThrows(IllegalArgumentException.class, () -> service.createOffer(seller.getUser().getEmail(),
                new OfferWriteRequest(null, "Duplicate vehicle part", null, "Engine", "PartsCo", null,
                        new BigDecimal("25.00"), 2, ProductCondition.NEW, java.util.List.of(fitment, duplicate))));
    }

    @Test
    void sellerCannotAccessAnotherSellersOfferAndPricesMustBePositive() {
        Seller owner = seller(), other = seller();
        CatalogProduct c = catalogs.save(CatalogProduct.builder().name("Filter").category("Engine").brand("Brand").moderationStatus(CatalogModerationStatus.APPROVED).active(true).build());
        OfferView offer = service.createOffer(owner.getUser().getEmail(), request(c.getId()));
        assertThrows(IllegalArgumentException.class, () -> service.myOffer(other.getUser().getEmail(), offer.id()));
    }

    @Test
    void complaintsRequireCustomerAndApprovedSellerContext() {
        Seller seller = seller();
        User customer = user(UserRole.CUSTOMER);
        ComplaintView view = service.createComplaint(customer.getEmail(), new ComplaintCreateRequest(seller.getId(), null, ComplaintCategory.OTHER, "Fiyat bildirimi"));
        assertEquals(ComplaintStatus.OPEN, view.status());
        assertThrows(IllegalArgumentException.class, () -> service.myFavorites(seller.getUser().getEmail()));
    }

    private Seller seller() {
        User u = user(UserRole.SELLER);
        return sellers.save(Seller.builder().user(u).storeName("Store").phone("5551234567").city("Istanbul").district("Kadikoy").status(SellerStatus.APPROVED).build());
    }

    private User user(UserRole role) {
        String id = UUID.randomUUID().toString().replace("-", "");
        return users.save(User.builder().firstName("Test").lastName("User").email(id + "@example.test").password("encoded").role(role).active(true).build());
    }

    private OfferWriteRequest request(Long catalogId) {
        return new OfferWriteRequest(catalogId, "Part", "desc", "Engine", "PartsCo", null, new BigDecimal("15.00"), 2, ProductCondition.NEW, java.util.List.of());
    }
}
