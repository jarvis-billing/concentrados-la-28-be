package com.co.jarvis.controller;

import com.co.jarvis.dto.BulkPresentationPriceUpdateRequest;
import com.co.jarvis.dto.BulkPresentationPriceUpdateResponse;
import com.co.jarvis.dto.PaginationDto;
import com.co.jarvis.dto.ProductDto;
import com.co.jarvis.dto.ProductStockTraceDto;
import com.co.jarvis.dto.UserDto;
import com.co.jarvis.service.CatalogService;
import com.co.jarvis.service.ProductService;
import com.co.jarvis.service.impl.LoginUserService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping(value = "/api/product", produces = MediaType.APPLICATION_JSON_VALUE)
public class ProductController extends GenericController<ProductDto, ProductService> {

    private static final Logger logger = LoggerFactory.getLogger(ProductController.class);

    @Autowired
    private ProductService service;

    @Autowired
    private LoginUserService loginUserService;

    @Autowired
    private CatalogService catalogService;

    @Override
    protected ProductService getService() {
        return service;
    }

    @GetMapping("/findByBarcode/{barcode}")
    public ResponseEntity<?> findByBarcode(@PathVariable String barcode) {
        logger.info("ProductController -> findByBarcode");
        logger.info("{}", loginUserService.getUserLoginContext());
        try {
            ProductDto product = service.findByPresentationsBarcode(barcode);
            if (product == null) {
                logger.warn("ProductController -> findByBarcode -> Producto no encontrado: {}", barcode);
                return ResponseEntity.status(404)
                        .body(Map.of("message", "El producto consultado no se encuentra registrado."));
            }
            return ResponseEntity.ok(product);
        } catch (Exception ex) {
            logger.error("ProductController -> findByBarcode -> Error interno del servidor: {}", ex.getMessage(), ex);
            return ResponseEntity.status(500)
                    .body(Map.of("message", "Ocurrió un error interno en el servidor."));
        }
    }

    @GetMapping("/paginate")
    public ResponseEntity<PaginationDto<ProductDto>> findAllPage(
            @RequestParam(required = false, name = "page-number", defaultValue = "0") int pageNumber,
            @RequestParam(required = false, name = "page-size", defaultValue = "10") int pageSize
    ) {
        logger.info("ProductController -> findAllPage");
        return ResponseEntity.ok(service.findAllPage(pageNumber, pageSize));
    }

    @GetMapping("/paginateSearch/{search}")
    public ResponseEntity<PaginationDto<ProductDto>> findAllPageSearch(
            @RequestParam(required = false, name = "page-number", defaultValue = "0") int pageNumber,
            @RequestParam(required = false, name = "page-size", defaultValue = "10") int pageSize,
            @PathVariable String search
    ) {
        logger.info("ProductController -> findAllPageSearch");
        return ResponseEntity.ok(service.findAllPageSearch(pageNumber, pageSize, search));
    }

    /**
     * POST /api/product/presentations/bulk-price-update
     * Actualiza en bloque los precios de venta y/o costo de múltiples presentaciones
     * identificadas por productId + barcode. Soporta errores parciales.
     */
    @PostMapping(value = "/presentations/bulk-price-update", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<BulkPresentationPriceUpdateResponse> bulkUpdatePresentationPrices(
            @Valid @RequestBody BulkPresentationPriceUpdateRequest request) {
        UserDto user = loginUserService.getUserLoginContext();
        logger.info("ProductController -> bulkUpdatePresentationPrices: entries={}, user={}",
                request.getUpdates() != null ? request.getUpdates().size() : 0,
                user != null ? user.getNumberIdentity() : "unknown");
        BulkPresentationPriceUpdateResponse response = service.bulkUpdatePresentationPrices(request, user);
        return ResponseEntity.ok(response);
    }

    /**
     * PATCH /api/product/{productId}/presentations/{presentationId}
     * Actualiza cualquier campo de una presentación específica identificada por su UUID.
     * Permite cambiar el barcode sin duplicar la presentación.
     */
    @PatchMapping(value = "/{productId}/presentations/{presentationId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> updatePresentation(
            @PathVariable String productId,
            @PathVariable String presentationId,
            @RequestBody com.co.jarvis.entity.Presentation patch) {
        logger.info("ProductController -> updatePresentation: productId={}, presentationId={}", productId, presentationId);
        try {
            com.co.jarvis.dto.ProductDto updated = service.updatePresentation(productId, presentationId, patch);
            return ResponseEntity.ok(updated);
        } catch (com.co.jarvis.util.exception.ResourceNotFoundException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            logger.error("Error updating presentation: {}", e.getMessage());
            return ResponseEntity.status(500).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * PATCH /api/product/{productId}/supplier-code
     * Body: { "presentation": "barcode o id", "supplierCode": "ABC123", "reassign": "true|false",
     *         "previousOwnerCode": "código nuevo opcional para el producto que tenía el código" }
     * Asigna (o quita, si viene vacío) el código del proveedor. Se usa desde el registro de compras.
     */
    @PatchMapping(value = "/{productId}/supplier-code", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> updateSupplierCode(@PathVariable String productId,
                                                @RequestBody Map<String, String> body) {
        String presentation = body.get("presentation");
        if (presentation == null || presentation.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Debe indicar la presentación"));
        }
        try {
            boolean reassign = "true".equalsIgnoreCase(body.get("reassign"));
            return ResponseEntity.ok(service.updateSupplierCode(productId, presentation, body.get("supplierCode"),
                    reassign, body.get("previousOwnerCode")));
        } catch (com.co.jarvis.util.exception.ResourceNotFoundException e) {
            return ResponseEntity.status(404).body(Map.of("message", e.getMessage()));
        } catch (com.co.jarvis.util.exception.DuplicateRecordException e) {
            return ResponseEntity.status(409).body(Map.of("message", e.getMessage()));
        }
    }

    @GetMapping(value = "/validateOrGenerateBarcode", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> validateOrGenerateBarcode(@RequestParam(required = false) String barcode) {
        logger.info("ProductController -> validateOrGenerateBarcode");
        String validBarcode = service.validateOrGenerateBarcode(barcode);
        return ResponseEntity.ok(Map.of("barcode", validBarcode));
    }

    @GetMapping(value = "/generatedProductCode", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> generatedProductCode() {
        logger.info("ProductController -> generatedProductCode");
        return ResponseEntity.ok(Map.of("value", service.generateNextProductCode()));
    }

    @GetMapping("/{id}/stock-trace")
    public ResponseEntity<ProductStockTraceDto> getStockTrace(@PathVariable String id) {
        logger.info("ProductController -> getStockTrace: productId={}", id);
        return ResponseEntity.ok(service.getStockTrace(id));
    }
}
