package org.recolo;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.recolo.model.option.OptionChainResponse;
import org.recolo.model.option.OptionChainResponseWrapper;
import org.recolo.model.option.OptionLeg;
import org.recolo.model.option.OptionPairEntry;
import org.recolo.model.optionexpiration.ExpirationDate;
import org.recolo.model.optionexpiration.OptionExpireDateResponseWrapper;
import org.recolo.model.quote.AllQuoteDetails;
import org.recolo.model.quote.QuoteResponseWrapper;
import org.recolo.oauth.OAuth1Interceptor;
import org.recolo.oauth.OAuthController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import com.github.scribejava.core.model.OAuth1AccessToken;
import com.github.scribejava.core.oauth.OAuth10aService;
import com.google.common.base.Strings;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@Tag(name = "Market Data", description = "E*Trade market quotes and option chains (requires OAuth token from /login)")
public class MarketDataAccessController
{
    public static Logger logger = LoggerFactory.getLogger(MarketDataAccessController.class);
    
    protected OAuth10aService oAuthService;
    protected OAuthController oAuthController;
    
    protected MarketDataAccessConfig config;

    HashMap<String, ExpirationDate> nextExpirationDates = new HashMap<>();
    
    private static final HashMap<String,String> EMPTY_HASHMAP = new HashMap<>();
    
    @Autowired
    public MarketDataAccessController(OAuth10aService oAuthService, OAuthController oAuthController, MarketDataAccessConfig config) 
    {
        this.oAuthService = oAuthService;
        this.oAuthController = oAuthController;
        this.config = config;
    }
    
    
    @CrossOrigin(origins = "*")
    @GetMapping("/optionsByStrike")
    @Operation(summary = "Option chain rows for the nearest strike across all expirations",
            description = "Fetches every expiration for symbol and emits one CSV row per expiration at the strike closest to `strike`.")
    @ApiResponse(responseCode = "200", description = "CSV: expiration,symbol,strike,optiontype,bid,ask,last,quotetype",
            content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
    public void getOptionStrike(HttpServletResponse response,
            @Parameter(description = "Ticker symbol", example = "QQQ") @RequestParam(name = "symbol", defaultValue = "qqq") String symbol,
            @Parameter(description = "Target strike price", example = "450") @RequestParam(name = "strike") String strike,
            @Parameter(description = "Call or Put", example = "Call") @RequestParam(name = "optionType", defaultValue = "Call") String optionType )
    {
        response.setContentType("text/csv");
        try( PrintWriter writer = response.getWriter())
        {
            RestTemplate restTemplate = serviceRestTemplate();
            if (restTemplate ==null)
            {
                logger.info("oAuth Token not ready");
                writer.println("oAuth Token not ready");      
                return;
            }
            String url = getUrl("optionexpiredate?symbol={symbol}&expiryType={expiryType}");
            
            Map<String, String> params = new HashMap<>();
            params.put("symbol", symbol);
            params.put("expiryType", "ALL");
      
            OptionExpireDateResponseWrapper optionDates = restTemplate.getForObject(url, OptionExpireDateResponseWrapper.class, params);
            logger.info("Option optionexpiredate request: {}, response: {}", url, optionDates);
            
            if (optionDates.getResponse() != null && optionDates.getResponse().getExpirationDates() !=null && optionDates.getResponse().getExpirationDates().size() > 0)
            {
                writer.println("expiration,symbol,strike,optiontype,bid,ask,last,quotetype");
                List<ExpirationDate> expirationDates = optionDates.getResponse().getExpirationDates();
                url = getUrl("optionchains?symbol={symbol}&expiryYear={expiryYear}&expiryMonth={expiryMonth}&expiryDay={expiryDay}&strikePriceNear={strikePriceNear}&chainType={chainType}&noOfStrikes=2");
                for (ExpirationDate exiration : expirationDates )
                {
                    String expiryYear = Integer.toString(exiration.getYear());
                    String expiryMonth = Integer.toString(exiration.getMonth());
                    String expiryDay = Integer.toString(exiration.getDay());
                    params = new HashMap<>();
                    params.put("symbol", symbol);
                    params.put("expiryYear", expiryYear);
                    params.put("expiryMonth", expiryMonth);
                    params.put("expiryDay", expiryDay);
                    params.put("strikePriceNear", strike);
                    params.put("chainType", optionType.toUpperCase());
                    logger.info("optionchains request for {}-{}-{} symbol {}, {} strike {}.", expiryYear, expiryMonth, expiryDay, symbol, optionType, strike);
                    OptionChainResponseWrapper optionChainWrapper = restTemplate.getForObject(url,  OptionChainResponseWrapper.class, params);
                    if (optionChainWrapper!=null && optionChainWrapper.getResponse()!=null && optionChainWrapper.getResponse().getOptionPairs()!=null)
                    {
                        OptionChainResponse optionChainResponse = optionChainWrapper.getResponse();
                        String expiration = optionChainResponse.getSelectedExpiration().toLocalDate().toString();
                        String qouteType = optionChainResponse.getQuoteType();
                        
                        List<OptionPairEntry> optionPairs = optionChainResponse.getOptionPairs();
                        OptionLeg option =  getCloestOption(optionPairs,optionType, strike);
                        if (option != null) 
                        {
                            double bid = option.getBid();
                            double ask = option.getAsk();
                            double last = option.getLastPrice();
                            // writer.println("expiration,symbol,strike,optiontype,bid,ask,last,quotetype");
                            writer.println(String.format("%s,%s,%s,%s,"
                                    + "%f,%f,%f,%s", 
                                    expiration, symbol, strike, optionType, 
                                    bid, ask, last, qouteType));
                            writer.flush();    
                        }
                    }
                    logger.info("optionchains response {}", optionChainWrapper);
                }
            }
            else
            {
                writer.println(String.format("Unable to get any {} option expirations for symbol %s", optionType, symbol));
                writer.flush();
            }
        }
        catch (IOException e)
        {
            logger.warn("Unable to handle option chain request",e);
        }
    }
    
    protected OptionLeg getCloestOption(List<OptionPairEntry> optionPairs, String optionType, String targetStrike) 
    {  
        double target = Double.parseDouble(targetStrike);
        OptionLeg bestLeg = null;
        for (OptionPairEntry optionPair : optionPairs)
        {
            OptionLeg leg; 
            if ("CALL".equalsIgnoreCase(optionType))
            {
                leg = optionPair.getCall();
            }
            else
            {
                leg = optionPair.getPut();
                
            }
            double legStrike = leg.getStrikePrice();
            if (Double.compare(legStrike, target) == 0)
            {
                return leg;
            }
            if (bestLeg == null)
            {
                bestLeg = leg;
            }
            else
            {
                if ( Math.abs(target - leg.getStrikePrice()) < Math.abs(target - bestLeg.getStrikePrice()) )
                {
                    bestLeg = leg;
                }
            }
        }
        logger.warn("Could not find an exact match for the strike {}, using option leg {}", targetStrike, bestLeg);
        return bestLeg;
        
        
    }
    
    @GetMapping("/quote")
    @Operation(summary = "Current quote for a symbol",  description = "Returns latest trade, bid/ask, open, previous close and volumes as CSV.")
    @ApiResponse(responseCode = "200", description = "CSV: symbol,last,bid,ask,open,previousclose,volume,previousvolume,status",
            content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
    public void getQuote(HttpServletResponse response,
            @Parameter(description = "Comma-separated ticker symbols", example = "QQQ,AAPL") @RequestParam(name = "symbols", defaultValue = "qqq") String symbols)
    {
        logger.info("Quote request: {}  ", symbols);
        try (PrintWriter writer = response.getWriter())
        {
            RestTemplate restTemplate = serviceRestTemplate();
            if (restTemplate == null)
            {
                writer.println(String.format("Marketdata API not ready to look up quote for %s", symbols));
                return;
            }
            
            
            if (Strings.isNullOrEmpty(symbols) || symbols.isBlank())
            {
                writer.println("No symbols passed in");
                return;
            }
            
            response.setContentType("text/csv");

            writer.println("symbol,last,bid,ask,open,previousclose,volume,previousvolume,1dte iv,nextdayrange,status");
            
            String[] symbolArr = symbols.split(",");
            for (String rawSymbol : symbolArr)
            {
                String symbol = rawSymbol.trim();
                if (symbol.isEmpty())
                {
                    continue;
                }
                try {
                    String url = getUrl("quote/" + symbol);
                    QuoteResponseWrapper qouteResponse = restTemplate.getForObject(url, QuoteResponseWrapper.class, EMPTY_HASHMAP);
                    if (qouteResponse == null || qouteResponse.getQuoteResponse() == null || qouteResponse.getQuoteResponse().getQuoteData() == null || qouteResponse.getQuoteResponse().getQuoteData().size() == 0 || qouteResponse.getQuoteResponse().getQuoteData().get(0).getAll() == null)
                    {
                        
                        writer.println(String.format("%s,,,,,,,,,,quote not ready", symbol));
                        
                    }
                    else
                    {
                
                        AllQuoteDetails allDetails = qouteResponse.getQuoteResponse().getQuoteData().get(0).getAll();
                        String quoteSymbol =  qouteResponse.getQuoteResponse().getQuoteData().get(0).getProduct().getSymbol();
                        
                        Double nextDayIV = getIVDouble(symbol);
                        String nextDayImpliedMoveRange = "N/A";
                               
                        if (nextDayIV != null)
                        {   
                            double expectedMovePercent = nextDayIV/16;
                            double last = allDetails.getLastTrade();
                            double expectedMove = expectedMovePercent*last;
                            double low = last - expectedMove;
                            double high = last + expectedMove;
                            nextDayImpliedMoveRange = String.format("%.2f - %.2f", low, high);
                        }
                        
                        String qouteDetails = String.format("%s,%f,%f,%f,"+
                                "%f,%f,%d,%d,%f,%s,"+ 
                                "%s",
                                quoteSymbol, allDetails.getLastTrade(), allDetails.getBid(), allDetails.getAsk(),
                                allDetails.getOpen(),  allDetails.getPreviousClose(), allDetails.getTotalVolume(), allDetails.getPreviousDayVolume(),nextDayIV,nextDayImpliedMoveRange,
                                
                                qouteResponse.getQuoteResponse().getQuoteData().get(0).getQuoteStatus()
                                ) ;
                        writer.println(qouteDetails);
                        
                        logger.info("Quote Details received: {}", qouteDetails);
                    }
                }
                catch (HttpClientErrorException e)
                {
                    writer.println(String.format("%s,,,,,,,,ERROR", symbol));
                    logger.warn("Exception while retrieving quote from ETrade API for symbol for {}", symbol, e);
                }
            }
            
            writer.flush();
        }
        catch (IOException e)
        {
            logger.warn("Exception while retrieving quote from ETrade API for symbol {}", symbols, e);
        }

    }
    
    
    
    @CrossOrigin(origins = "*")
    @GetMapping("/optionChain")
    @Operation(summary = "Full option chain for a symbol", description = "Emits every option pair (call/put legs) from the E*Trade option chain response.")
    @ApiResponse(responseCode = "200", description = "CSV option pair rows", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
    public void getOptionChain(HttpServletResponse response,
            @Parameter(description = "Ticker symbol", example = "QQQ") @RequestParam(name = "symbol", defaultValue = "qqq") String symbol )
    {
        
        logger.info("Full Option Chain: {}  ", symbol);
        try (PrintWriter writer = response.getWriter())
        {
            RestTemplate restTemplate = serviceRestTemplate();
            if (restTemplate ==null)
            {
                logger.info("oAuth Token not ready");
                writer.println("oAuth Token not ready");      
                return;
            }
            
            String url = getUrl("optionchains?symbol={symbol}");
            
            Map<String, String> params = new HashMap<>();
            params.put("symbol", symbol);
            
            OptionChainResponseWrapper optionChainWrapper = restTemplate.getForObject(url,  OptionChainResponseWrapper.class, params);
            OptionChainResponse optionChainResponse = optionChainWrapper.getResponse();
            List<OptionPairEntry> optionPairs = optionChainResponse.getOptionPairs();
            for (OptionPairEntry optionPair : optionPairs)
            {
                writer.println(optionPair.toString());
            }
            
        }
        catch (IOException e)
        {
            logger.warn("Exception while retrieving quote from ETrade API for symbol {}", symbol, e);
        }

        
    }
    
    
    @CrossOrigin(origins = "*")
    @GetMapping("/getIV")
    @Operation(summary = "Gets the nextday IV for a symbol", description = "Fetches the nearest expiration and averages the IV of the ATM option(s); when the underlying price sits equidistant between two strikes the IVs of both closest strikes are averaged.")
    public ResponseEntity<Double>  getIV(@Parameter(description = "Ticker symbol", example = "QQQ") @RequestParam(name = "symbol", defaultValue = "qqq") String symbol)
    {
        ResponseEntity<Double> responseEntity = ResponseEntity.notFound().build();
        Double iv = getIVDouble(symbol);
        if (iv != null)
        {
            responseEntity =  ResponseEntity.ok(iv);
        }

        return responseEntity;
    }
    
    
    
    public Double getIVDouble(String symbol)
    {
       
        logger.info("Get IV request: {}  ", symbol);
        RestTemplate restTemplate = serviceRestTemplate();
        if (restTemplate ==null)
        {
            logger.info("oAuth Token not ready");
            return null;
        }
        java.time.LocalDate today = java.time.LocalDate.now();
        ExpirationDate nextExpiration = nextExpirationDates.get(symbol);
        
        if (nextExpiration == null || nextExpiration.toLocalDate().isEqual(today))
        {
            String expiryUrl = getUrl("optionexpiredate?symbol={symbol}&expiryType={expiryType}");
            Map<String, String> expiryParams = new HashMap<>();
            expiryParams.put("symbol", symbol);
            expiryParams.put("expiryType", "ALL");
            OptionExpireDateResponseWrapper optionDates = restTemplate.getForObject(expiryUrl, OptionExpireDateResponseWrapper.class, expiryParams);

           
            if (optionDates != null && optionDates.getResponse() != null && optionDates.getResponse().getExpirationDates() != null)
            {
               
                for (ExpirationDate expiry : optionDates.getResponse().getExpirationDates())
                {
                    if (expiry == null || expiry.getYear() <= 0 || expiry.getMonth() <= 0 || expiry.getDay() <= 0)
                    {
                        continue;
                    }
                    java.time.LocalDate date = expiry.toLocalDate();
                    if (date.isBefore(today) || date.isEqual(today) )
                    {
                        continue;
                    }
                    if (nextExpiration == null || date.isBefore(nextExpiration.toLocalDate()))
                    {
                        nextExpiration = expiry;
                    }
                }
            }
        }
            
        if (nextExpiration == null)
        {
            return null;
            
        }


        String chainUrl = getUrl("optionchains?symbol={symbol}&expiryYear={expiryYear}&expiryMonth={expiryMonth}&expiryDay={expiryDay}");
        Map<String, String> chainParams = new HashMap<>();
        chainParams.put("symbol", symbol);
        chainParams.put("expiryYear", Integer.toString(nextExpiration.getYear()));
        chainParams.put("expiryMonth", Integer.toString(nextExpiration.getMonth()));
        chainParams.put("expiryDay", Integer.toString(nextExpiration.getDay()));
   
        OptionChainResponseWrapper optionChainWrapper = restTemplate.getForObject(chainUrl, OptionChainResponseWrapper.class, chainParams);
        OptionChainResponse optionChainResponse = optionChainWrapper == null ? null : optionChainWrapper.getResponse();
        if (optionChainResponse == null || optionChainResponse.getOptionPairs() == null || optionChainResponse.getOptionPairs().isEmpty())
        {
            return null;
        }


        double nearPrice = optionChainResponse.getNearPrice();
        List<OptionPairEntry> optionPairs = optionChainResponse.getOptionPairs();

        OptionPairEntry nearestPair = null;
        OptionPairEntry secondPair = null;
        double nearestDistance = Double.MAX_VALUE;
        double secondDistance = Double.MAX_VALUE;
        for (OptionPairEntry pair : optionPairs)
        {
            OptionLeg leg = pair.getCall() != null ? pair.getCall() : pair.getPut();
            if (leg == null || leg.getStrikePrice() <= 0)
            {
                continue;
            }
            double distance = Math.abs(leg.getStrikePrice() - nearPrice);
            if (distance < nearestDistance)
            {
                secondPair = nearestPair;
                secondDistance = nearestDistance;
                nearestPair = pair;
                nearestDistance = distance;
            }
            else if (distance < secondDistance)
            {
                secondPair = pair;
                secondDistance = distance;
            }
        }

        if (nearestPair == null)
        {
            return null;
        }

        double nearestIv = averageIv(nearestPair);

        if (secondPair != null && Math.abs(secondDistance - nearestDistance) < 1e-9)
        {
            double secondIv = averageIv(secondPair);
            double avgIv = (nearestIv + secondIv) / 2.0;
            return avgIv;
        }
        else
        {
            return nearestIv;
        }
        
    }

    private static double strikeOf(OptionPairEntry pair)
    {
        OptionLeg leg = pair.getCall() != null ? pair.getCall() : pair.getPut();
        return leg == null ? 0.0 : leg.getStrikePrice();
    }

    private static double averageIv(OptionPairEntry pair)
    {
        double callIv = ivOf(pair.getCall());
        double putIv = ivOf(pair.getPut());
        if (callIv > 0 && putIv > 0)
        {
            return (callIv + putIv) / 2.0;
        }
        return callIv > 0 ? callIv : putIv;
    }

    private static double ivOf(OptionLeg leg)
    {
        if (leg == null || leg.getGreeks() == null)
        {
            return 0.0;
        }
        return leg.getGreeks().getIv();
    }
    
    public RestTemplate serviceRestTemplate() {
        OAuth1AccessToken token = oAuthController.getActiveToken();
        if (token == null)
        {
            logger.info("oAuth Token not ready");
            return null;
        }
        RestTemplate restTemplate = new RestTemplate();
        restTemplate.setInterceptors(Collections.singletonList(new OAuth1Interceptor(oAuthService, token)));
        return restTemplate;
    }
    
    public String getUrl(String actionSuffix)
    {
        return config.getBaseUrl() + "/v1/market/" + actionSuffix;
    }
}
