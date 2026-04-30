#ifndef __ADC_H
#define __ADC_H

#include "stm32f103xb.h"

#define ADC_ADC1_CHY_GPIO_CLK_ENABLE() do{      							\
                                        RCC->APB2ENR |= RCC_APB2ENR_IOPAEN; \
                                        RCC->APB2ENR |= RCC_APB2ENR_IOPBEN; \
                                    }while(0)
                                    
#define ADC_ADC1_CHY_CLK_ENABLE()      do{ RCC->APB2ENR |= RCC_APB2ENR_ADC1EN; }while (0)                                    
        
#define ADC_ADC1_CHY0_GPIO_PORT         GPIOA
#define ADC_ADC1_CHY0_GPIO_PIN          GPIO_PIN_0     /* ADCX通道Y引脚, 这里使用PA0 */
#define ADC_ADC1_CHY0                   0

#define ADC_ADC1_CHY1_GPIO_PORT         GPIOA
#define ADC_ADC1_CHY1_GPIO_PIN          GPIO_PIN_1     /* ADCX通道Y引脚, 这里使用PA0 */
#define ADC_ADC1_CHY1                   1

#define ADC_ADC1_CHY4_GPIO_PORT         GPIOA
#define ADC_ADC1_CHY4_GPIO_PIN          GPIO_PIN_4     /* ADCX通道Y引脚, 这里使用PA0 */
#define ADC_ADC1_CHY4                   4
#define ADC_ADC1_CHY6_GPIO_PORT          GPIOA
#define ADC_ADC1_CHY6_GPIO_PIN           GPIO_PIN_6     /* ADCX通道Y引脚, 这里使用PA0 */
#define ADC_ADC1_CHY6                   6  
#define ADC_ADCX                         ADC1           /* ADCX选择ADC1 */ 

#define ADC_ADC1_CHY8_GPIO_PORT         GPIOB
#define ADC_ADC1_CHY8_GPIO_PIN          GPIO_PIN_0     /* ADCX通道Y引脚, 这里使用PA0 */
#define ADC_ADC1_CHY8                   8



void adc_init(void);
uint32_t adc_get_result(uint8_t ch);
uint32_t adc_get_result_average(uint8_t ch, uint8_t times);
void adc_get_multiple_results(uint8_t ch1, uint8_t ch2);


#endif
