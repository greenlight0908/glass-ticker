package app.glassticker;

import java.io.IOException;

/**
 * 시세 공급원. 지금은 YahooSource 하나뿐이지만, 한국투자증권 Open API 같은
 * 실시간 소스를 붙일 때 이 인터페이스만 구현해서 TickerService 에서 갈아 끼우면 된다.
 */
public interface QuoteSource {
    Quote fetch(Instrument inst) throws IOException;
}
