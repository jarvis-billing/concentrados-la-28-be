package com.co.jarvis.dto;

import com.co.jarvis.enums.EPaymentType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Corrección de una factura de compra en datos que NO afectan inventario.
 * Los campos nulos no se modifican. Cantidades y productos no se pueden cambiar.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PurchaseInvoiceCorrectionRequest {
    private String reason;
    private String invoiceNumber;
    private LocalDate invoiceDate;
    private String supplierId;
    private EPaymentType paymentType;
    private BigDecimal freightRate;
    private List<ItemCorrection> items;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ItemCorrection {
        /** Posición del ítem en la factura */
        private Integer index;
        /** Código de barras de la presentación (se verifica contra el ítem en esa posición) */
        private String presentationBarcode;
        private BigDecimal unitCost;
        private BigDecimal vatRate;
        private Boolean applyFreight;
    }
}
