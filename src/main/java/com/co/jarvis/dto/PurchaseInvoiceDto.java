package com.co.jarvis.dto;

import com.co.jarvis.enums.EPaymentType;
import com.co.jarvis.enums.EPurchaseInvoiceStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import com.co.jarvis.entity.LinkedPayment;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class PurchaseInvoiceDto implements Serializable {
    private String id;
    private String invoiceNumber;
    private SupplierRefDto supplier;
    private LocalDate invoiceDate;
    private EPaymentType paymentType;
    private OffsetDateTime date;
    private List<PurchaseInvoiceItemDto> items;
    private BigDecimal subtotal;
    private BigDecimal totalVat;
    private BigDecimal freightRate;
    private BigDecimal freightCost;
    private BigDecimal totalAmount;
    private EPurchaseInvoiceStatus status;
    private UserDto creationUser;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private String paymentStatus;
    private BigDecimal totalPaid;
    private List<LinkedPayment> linkedPayments;
    private List<com.co.jarvis.entity.PurchaseInvoiceCorrection> corrections;

    /**
     * Solo entrada (al crear): pago nuevo que se registra junto con la factura.
     * Obligatorio en facturas de contado si los anticipos no cubren el total.
     */
    private SupplierPaymentDto newPayment;

    /**
     * Solo entrada (al crear): anticipos del proveedor que se aplican a la factura.
     */
    private List<String> advancePaymentIds;
}
