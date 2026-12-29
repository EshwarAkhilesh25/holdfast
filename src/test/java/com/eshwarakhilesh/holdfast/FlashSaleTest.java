package com.eshwarakhilesh.holdfast;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import com.eshwarakhilesh.holdfast.simulation.FlashSale;
import com.eshwarakhilesh.holdfast.simulation.FlashSale.Progress;
import com.eshwarakhilesh.holdfast.stock.Product;
import com.eshwarakhilesh.holdfast.stock.StockService;

@SpringBootTest(properties = "holdfast.simulations-enabled=true")
class FlashSaleTest {
  @Autowired private StockService stock;
  @Autowired private FlashSale sale;

  @Test
  void aThousandBuyersOverFiveWarehousesGetExactlyWhatIsThere() throws Exception {
    Product product = stock.add("SALE-1", "Lamp", "", "Lighting", 10_000);
    for (String warehouse : new String[] {"BLR", "BOM", "DEL", "CCU", "HYD"}) {
      stock.change(product.id(), warehouse, 40, "Delivery");
    }

    sale.start(product.id(), 1_000);
    Progress result = sale.latest();
    for (int i = 0; result.verdict() == null && i < 600; i++) {
      Thread.sleep(100);
      result = sale.latest();
    }

    assertThat(result.verdict()).isNotNull();
    assertThat(result.failed()).isZero();
    assertThat(result.arrived()).isEqualTo(1_000);
    assertThat(result.ordered() + result.soldOut()).isEqualTo(1_000);
    // Everything was sold: nobody got the 201st lamp, and none was left behind.
    assertThat(result.ordered()).isEqualTo(200);
    assertThat(result.verdict().oversold()).isZero();
    assertThat(result.verdict().stockAfter()).isZero();
    assertThat(result.verdict().ledgerErrors()).isZero();
  }
}
