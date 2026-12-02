package com.co.jarvis.service;

import java.math.BigDecimal;

import com.co.jarvis.dto.BulkPresentationPriceUpdateRequest;
import com.co.jarvis.dto.BulkPresentationPriceUpdateResponse;
import com.co.jarvis.dto.DisplayStock;
import com.co.jarvis.dto.PaginationDto;
import com.co.jarvis.dto.ProductDto;
import com.co.jarvis.dto.ProductStockTraceDto;
import com.co.jarvis.dto.UserDto;
import com.co.jarvis.entity.Product;

public interface ProductService extends BaseService<ProductDto> {

    PaginationDto<ProductDto> findAllPage(int pageNumber, int pageSize);

    PaginationDto<ProductDto> findAllPageSearch(int pageNumber, int pageSize, String search);

    /**
     * Actualiza en bloque los precios (venta y/o costo) de presentaciones específicas
     * identificadas por productId + barcode. Cada producto se procesa de forma atómica;
     * los errores son reportados parcialmente sin detener el resto del procesamiento.
     */
    BulkPresentationPriceUpdateResponse bulkUpdatePresentationPrices(
            BulkPresentationPriceUpdateRequest request, UserDto user);

    ProductDto findByPresentationsBarcode(String barcode);

    void decreaseStock(Product product, BigDecimal amount);

    void increaseStock(Product product, BigDecimal amount);

    String validateOrGenerateBarcode(String barcode);

    String generateNextProductCode();

    DisplayStock computeDisplayStock(Product product);

    /**
     * Actualiza cualquier campo de una presentación específica identificada por su UUID.
     * Permite cambiar el barcode sin duplicar ni perder la presentación.
     *
     * @param productId        ID del producto que contiene la presentación
     * @param presentationId   UUID de la presentación a actualizar
     * @param patch            Campos a actualizar (todos los del objeto Presentation)
     * @return ProductDto actualizado
     */
    ProductDto updatePresentation(String productId, String presentationId,
                                  com.co.jarvis.entity.Presentation patch);

    /**
     * Asigna el código del proveedor a una presentación (identificada por barcode o id).
     * Como hay un solo código por producto, se quita de las demás presentaciones del producto.
     * Un código vacío elimina el código de la presentación.
     * Con reassign = true, si el código ya está en otro producto se le quita para asignarlo a este;
     * si viene previousOwnerCode, ese producto anterior queda con ese nuevo código (si no, queda sin código).
     */
    ProductDto updateSupplierCode(String productId, String presentationRef, String supplierCode,
                                  boolean reassign, String previousOwnerCode);

    ProductStockTraceDto getStockTrace(String productId);
}
